package com.example.sport;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.LinkedMultiValueMap;
import tools.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@ConditionalOnProperty(name = {"sport.telegram.enabled", "sport.telegram.polling"}, havingValue = "true")
class TelegramClient {
    record Update(long id, long chatId, long fromId, String name, String text, boolean privateChat,
                  String callbackId, String data, double latitude, double longitude) {}

    record Reply(String text, List<List<Map<String, String>>> keyboard) {
        static Reply of(String text) { return new Reply(text, List.of()); }
    }

    static Map<String, String> button(String label, String data) {
        return Map.of("text", label, "callback_data", data);
    }

    private final RestClient rest;

    TelegramClient(@Value("${sport.telegram.bot-token}") String token) {
        if (token.isBlank()) {
            throw new IllegalStateException("Задай SPORT_TG_TOKEN для Telegram-бота.");
        }
        var factory = new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(Duration.ofSeconds(40)); // long polling ждёт до 25 с
        this.rest = RestClient.builder()
            .requestFactory(factory)
            .baseUrl("https://api.telegram.org/bot" + token)
            .build();
    }

    List<Update> updates(long offset) {
        JsonNode root = rest.post().uri("/getUpdates")
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("offset", offset, "timeout", 25,
                "allowed_updates", List.of("message", "callback_query")))
            .retrieve().body(JsonNode.class);
        var result = new ArrayList<Update>();
        if (root == null || !root.path("ok").asBoolean()) return result;
        for (var node : root.path("result")) {
            long id = node.path("update_id").asLong();
            var callback = node.path("callback_query");
            if (!callback.isMissingNode()) {
                var from = callback.path("from");
                var chat = callback.path("message").path("chat");
                result.add(new Update(id, chat.path("id").asLong(), from.path("id").asLong(),
                    from.path("first_name").asText(""), "", "private".equals(chat.path("type").asText()),
                    callback.path("id").asText(""), callback.path("data").asText(""), 0, 0));
                continue;
            }
            var message = node.path("message");
            if (message.isMissingNode()) {
                result.add(new Update(id, 0, 0, "", "", false, "", "", 0, 0));
                continue;
            }
            var from = message.path("from");
            String name = from.path("first_name").asText("");
            if (!from.path("last_name").asText("").isEmpty()) name += " " + from.path("last_name").asText();
            var location = message.path("location");
            result.add(new Update(id, message.path("chat").path("id").asLong(), from.path("id").asLong(),
                name, message.path("text").asText(""), "private".equals(message.path("chat").path("type").asText()),
                "", "", location.path("latitude").asDouble(Double.NaN), location.path("longitude").asDouble(Double.NaN)));
        }
        return result;
    }

    void sendPhoto(long chatId, byte[] png, String caption) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("chat_id", Long.toString(chatId));
        body.add("photo", new ByteArrayResource(png) {
            @Override public String getFilename() { return "qr.png"; }
        });
        body.add("caption", caption);
        rest.post().uri("/sendPhoto").contentType(MediaType.MULTIPART_FORM_DATA)
            .body(body).retrieve().toBodilessEntity();
    }

    void answer(String callbackId, String text) {
        rest.post().uri("/answerCallbackQuery").contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("callback_query_id", callbackId, "text", text)).retrieve().toBodilessEntity();
    }

    void send(long chatId, String text) {
        send(chatId, text, List.of());
    }

    void send(long chatId, String text, List<List<Map<String, String>>> keyboard) {
        while (text.length() > 4000) {
            int end = text.lastIndexOf('\n', 4000);
            if (end <= 0) end = Character.isHighSurrogate(text.charAt(3999)) ? 3999 : 4000;
            send(chatId, text.substring(0, end));
            text = text.substring(end).stripLeading();
        }
        var body = new java.util.HashMap<String, Object>();
        body.put("chat_id", chatId);
        body.put("text", !text.isEmpty() && Character.isLetter(text.codePointAt(0)) ? "💬 " + text : text);
        body.put("link_preview_options", Map.of("is_disabled", true));
        if (!keyboard.isEmpty()) body.put("reply_markup", Map.of("inline_keyboard", keyboard));
        rest.post().uri("/sendMessage").contentType(MediaType.APPLICATION_JSON)
            .body(body).retrieve().toBodilessEntity();
    }

    void setMyCommands() {
        rest.post().uri("/setMyCommands").contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("commands", List.of(
                Map.of("command", "start", "description", "Начать работу"),
                Map.of("command", "register", "description", "Создать аккаунт"),
                Map.of("command", "cancel", "description", "Отменить действие"),
                Map.of("command", "help", "description", "Помощь"),
                Map.of("command", "points", "description", "Баллы"),
                Map.of("command", "activity", "description", "Посещения"),
                Map.of("command", "bonuses", "description", "Мои скидки"),
                Map.of("command", "catalog", "description", "Каталог скидок"),
                Map.of("command", "competitions", "description", "Мои результаты"),
                Map.of("command", "profile", "description", "Профиль"),
                Map.of("command", "achievements", "description", "Достижения"),
                Map.of("command", "calendar", "description", "Календарь соревнований"),
                Map.of("command", "visit", "description", "Записать посещение"),
                Map.of("command", "visitors", "description", "Посетители ФОК"),
                Map.of("command", "qr", "description", "QR-код входа"),
                Map.of("command", "redeem", "description", "Применить скидку"),
                Map.of("command", "newcompetition", "description", "Опубликовать протокол"),
                Map.of("command", "addfacility", "description", "Создать ФОК"),
                Map.of("command", "addorg", "description", "Создать организацию"),
                Map.of("command", "finduser", "description", "Найти пользователя и назначить роли"),
                Map.of("command", "stats", "description", "Статистика платформы"),
                Map.of("command", "events", "description", "Протоколы соревнований"),
                Map.of("command", "me", "description", "Мой аккаунт"))))
            .retrieve().toBodilessEntity();
    }
}
