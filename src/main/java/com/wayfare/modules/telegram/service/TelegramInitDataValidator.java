package com.wayfare.modules.telegram.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
@Slf4j
public class TelegramInitDataValidator {

    private static final long MAX_AUTH_AGE_SECONDS = 86_400L; // 24 giờ
    private final ObjectMapper objectMapper;

    public record ValidatedAdmin(String userId, String username, String firstName) {}

    public ValidatedAdmin validate(String initData, String botToken) {
        if (initData == null || initData.isBlank() || botToken == null || botToken.isBlank()) {
            return null;
        }
        try {
            Map<String, String> params = new TreeMap<>();
            String receivedHash = null;

            for (String pair : initData.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                if ("hash".equals(key)) {
                    receivedHash = value;
                } else {
                    params.put(key, value);
                }
            }

            if (receivedHash == null || receivedHash.isBlank()) {
                log.warn("Telegram initData missing hash.");
                return null;
            }

            String dataCheckString = params.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining("\n"));

            byte[] secretKey = hmacSha256("WebAppData".getBytes(StandardCharsets.UTF_8), botToken.getBytes(StandardCharsets.UTF_8));
            byte[] computedBytes = hmacSha256(secretKey, dataCheckString.getBytes(StandardCharsets.UTF_8));
            String computedHash = toHex(computedBytes);

            boolean hashMatches = MessageDigest.isEqual(
                    computedHash.toLowerCase().getBytes(StandardCharsets.UTF_8),
                    receivedHash.toLowerCase().getBytes(StandardCharsets.UTF_8)
            );
            if (!hashMatches) {
                log.warn("Telegram initData HMAC mismatch.");
                return null;
            }

            String authDateRaw = params.get("auth_date");
            if (authDateRaw != null) {
                long authDate = Long.parseLong(authDateRaw);
                long age = Math.abs(Instant.now().getEpochSecond() - authDate);
                if (age > MAX_AUTH_AGE_SECONDS) {
                    log.warn("Telegram initData expired (age={}s).", age);
                    return null;
                }
            }

            String userJson = params.get("user");
            if (userJson == null || userJson.isBlank()) {
                return null;
            }
            JsonNode userNode = objectMapper.readTree(userJson);
            String userId = userNode.path("id").asText("");
            if (userId.isBlank()) {
                return null;
            }
            String username = userNode.path("username").asText("Admin");
            String firstName = userNode.path("first_name").asText("Admin");
            return new ValidatedAdmin(userId, username, firstName);
        } catch (Exception e) {
            log.warn("Failed validating Telegram initData: {}", e.getMessage());
            return null;
        }
    }

    private byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}

