package core;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * TelegramBotNotifier — простой класс для отправки сообщений в Telegram.
 * Теперь поддерживает передачу токена и chatId через конструктор.
 */
public class TelegramBotNotifier {

    private final String token;
    private final String chatId;
    private final HttpClient httpClient;

    /** Новый конструктор — принимает токен и chatId */
    public TelegramBotNotifier(String token, String chatId) {
        this.token = token;
        this.chatId = chatId;
        this.httpClient = HttpClient.newHttpClient();
    }

    /** Старый пустой конструктор (на случай совместимости) */
    public TelegramBotNotifier() {
        this.token = null;
        this.chatId = null;
        this.httpClient = HttpClient.newHttpClient();
    }

    /** Отправка сообщения в Telegram */
    public void sendMessage(String message) {
        if (token == null || chatId == null) {
            System.err.println("[TelegramBotNotifier] ⚠ Token or ChatId not set. Message not sent: " + message);
            return;
        }

        try {
            String url = String.format(
                    "https://api.telegram.org/bot%s/sendMessage?chat_id=%s&text=%s",
                    token, chatId, encode(message)
            );

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

            if (resp.statusCode() != 200) {
                System.err.println("[TelegramBotNotifier] ❌ Failed to send message: " + resp.body());
            }
        } catch (IOException | InterruptedException e) {
            System.err.println("[TelegramBotNotifier] ❌ Exception: " + e.getMessage());
        }
    }

    private String encode(String message) {
        return message.replace(" ", "%20")
                .replace("\n", "%0A")
                .replace("|", "%7C");
    }
}
