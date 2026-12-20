package com.example.sport;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
class CheckInEvents {
    record Event(long id, String name, String status, String message, String time) {}

    private static final int HISTORY = 20;
    private final AtomicLong sequence = new AtomicLong(System.currentTimeMillis());
    private final Map<Long, CopyOnWriteArrayList<SseEmitter>> listeners = new ConcurrentHashMap<>();
    private final Map<Long, Deque<Event>> history = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "checkin-heartbeat");
        thread.setDaemon(true);
        return thread;
    });

    CheckInEvents() {
        heartbeat.scheduleWithFixedDelay(this::ping, 25, 25, TimeUnit.SECONDS);
    }

    SseEmitter subscribe(long facility, long since) {
        var emitter = new SseEmitter(30 * 60_000L);
        var facilityListeners = listeners.computeIfAbsent(facility, key -> new CopyOnWriteArrayList<>());
        synchronized (history.computeIfAbsent(facility, key -> new ArrayDeque<>())) {
            facilityListeners.add(emitter);
            emitter.onCompletion(() -> facilityListeners.remove(emitter));
            emitter.onTimeout(emitter::complete);
            emitter.onError(error -> facilityListeners.remove(emitter));
            try {
                emitter.send(SseEmitter.event().name("ready").reconnectTime(3000).data("ok"));
                if (since >= 0) {
                    for (var event : recent(facility, since)) {
                        emitter.send(builder(event));
                    }
                }
            } catch (IOException | IllegalStateException exception) {
                facilityListeners.remove(emitter);
            }
        }
        return emitter;
    }

    void publish(long facility, String name, String status, String message, String time) {

        var recent = history.computeIfAbsent(facility, key -> new ArrayDeque<>());
        synchronized (recent) {
            var event = new Event(sequence.incrementAndGet(), name, status, message, time);
            recent.addLast(event);
            while (recent.size() > HISTORY) recent.removeFirst();
            send(facility, builder(event));
        }
    }

    List<Event> recent(long facility, long since) {
        var recent = history.get(facility);
        if (recent == null) {
            return List.of();
        }
        synchronized (recent) {
            var result = new ArrayList<Event>();
            for (var event : recent) {
                if (event.id() > since) result.add(event);
            }
            return result;
        }
    }

    private SseEmitter.SseEventBuilder builder(Event event) {
        return SseEmitter.event().id(Long.toString(event.id())).name("check-in").data(event, MediaType.APPLICATION_JSON);
    }

    private void ping() {
        listeners.keySet().forEach(facility -> send(facility, SseEmitter.event().name("heartbeat").data("ok")));
    }

    private void send(long facility, SseEmitter.SseEventBuilder event) {
        List<SseEmitter> facilityListeners = listeners.get(facility);
        if (facilityListeners == null) {
            return;
        }
        for (SseEmitter emitter : facilityListeners) {
            try {
                emitter.send(event);
            } catch (IOException | IllegalStateException exception) {
                facilityListeners.remove(emitter);
                emitter.completeWithError(exception);
            }
        }
    }

    @PreDestroy
    void shutdown() {
        heartbeat.shutdownNow();
    }
}
