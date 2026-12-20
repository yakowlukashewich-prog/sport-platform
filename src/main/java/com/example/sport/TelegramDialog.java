package com.example.sport;

interface TelegramDialog {
    boolean inProgress(long accountId);
    TelegramClient.Reply accept(long accountId, String text);
    void cancel(long accountId);
}
