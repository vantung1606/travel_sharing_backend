package com.wayfare.modules.telegram;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wayfare.modules.telegram.service.TelegramInitDataValidator;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class TelegramInitDataValidatorTest {

    private final TelegramInitDataValidator validator = new TelegramInitDataValidator(new ObjectMapper());
    private static final String BOT_TOKEN = "123456:TEST_TOKEN_XYZ";

    @Test
    void acceptsValidSignedInitData() throws Exception {
        long now = Instant.now().getEpochSecond();
        String userJson = "{\"id\":998877,\"username\":\"vantung\",\"first_name\":\"Tung\"}";
        String initData = sign(Map.of(
                "auth_date", String.valueOf(now),
                "query_id", "AAHdF6IQAAAAAN0XohDhrOrc",
                "user", userJson
        ), BOT_TOKEN);

        TelegramInitDataValidator.ValidatedAdmin admin = validator.validate(initData, BOT_TOKEN);
        assertNotNull(admin);
        assertEquals("998877", admin.userId());
        assertEquals("vantung", admin.username());
    }

    @Test
    void rejectsTamperedInitData() throws Exception {
        long now = Instant.now().getEpochSecond();
        String initData = sign(Map.of(
                "auth_date", String.valueOf(now),
                "user", "{\"id\":998877,\"username\":\"vantung\"}"
        ), BOT_TOKEN);

        String tampered = initData.replace("998877", "111111");
        assertNull(validator.validate(tampered, BOT_TOKEN));
    }

    @Test
    void rejectsExpiredInitData() throws Exception {
        long oldTime = Instant.now().getEpochSecond() - 90_000L;
        String initData = sign(Map.of(
                "auth_date", String.valueOf(oldTime),
                "user", "{\"id\":998877,\"username\":\"vantung\"}"
        ), BOT_TOKEN);

        assertNull(validator.validate(initData, BOT_TOKEN));
    }

    private String sign(Map<String, String> params, String botToken) throws Exception {
        Map<String, String> sorted = new TreeMap<>(params);
        String checkString = sorted.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("\n"));

        byte[] secret = hmac("WebAppData".getBytes(StandardCharsets.UTF_8), botToken.getBytes(StandardCharsets.UTF_8));
        byte[] hashBytes = hmac(secret, checkString.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : hashBytes) {
            hex.append(String.format("%02x", b & 0xff));
        }
        sorted.put("hash", hex.toString());

        return sorted.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }
}

