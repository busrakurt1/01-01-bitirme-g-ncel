package com.cvbuilder.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * TranslationService
 * Zincirleme AI Sistemi (Fallback Mechanism):
 * 1. Gemini (Multi-Key) -> PRIMARY
 * 2. Groq (Multi-Key)   -> SECONDARY
 * 3. DeepSeek (Multi-Key) -> TERTIARY
 */
@Service
public class TranslationService {

    // ==========================================
    // 1. GEMINI CONFIG (PRIMARY)
    // ==========================================
    @Value("${gemini.api.keys}")
    private String geminiApiKeysString;
    @Value("${gemini.model}")
    private String geminiModel;
    @Value("${gemini.api.url:https://generativelanguage.googleapis.com/v1beta}")
    private String geminiBaseUrl;

    // ==========================================
    // 2. GROQ CONFIG (SECONDARY)
    // ==========================================
    @Value("${groq.api.keys:}")
    private String groqApiKeysString;
    @Value("${groq.api.url:https://api.groq.com/openai/v1/chat/completions}")
    private String groqUrl;
    @Value("${groq.model:llama-3.1-8b-instant}")
    private String groqModel;

    // ==========================================
    // 3. DEEPSEEK CONFIG (TERTIARY)
    // ==========================================
    @Value("${deepseek.api.keys:}")
    private String deepSeekApiKeysString;
    @Value("${deepseek.api.url:https://api.deepseek.com/chat/completions}")
    private String deepSeekUrl;
    @Value("${deepseek.model:deepseek-chat}")
    private String deepSeekModel;

    // Anahtar Listeleri ve İndeksler
    private List<String> geminiKeys;
    private List<String> groqKeys;
    private List<String> deepSeekKeys;

    private final AtomicInteger currentGeminiIndex = new AtomicInteger(0);
    private final AtomicInteger currentGroqIndex = new AtomicInteger(0);
    private final AtomicInteger currentDeepSeekIndex = new AtomicInteger(0);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TranslationService() {
        this.restTemplate = new RestTemplateBuilder()
                .setConnectTimeout(Duration.ofSeconds(30))
                .setReadTimeout(Duration.ofSeconds(120))
                .build();
    }

    @PostConstruct
    public void init() {
        // 1. Gemini Init
        this.geminiKeys = parseKeys(geminiApiKeysString);
        if (this.geminiKeys.isEmpty()) System.err.println("UYARI: Gemini anahtarları yok!");

        // 2. Groq Init
        this.groqKeys = parseKeys(groqApiKeysString);
        if (this.groqKeys.isEmpty()) System.err.println("UYARI: Groq anahtarları yok!");

        // 3. DeepSeek Init
        this.deepSeekKeys = parseKeys(deepSeekApiKeysString);
    }

    private List<String> parseKeys(String raw) {
        List<String> list = new ArrayList<>();
        if (raw != null && !raw.isBlank()) {
            for (String k : raw.split(",")) {
                String t = k.trim();
                if (!t.isEmpty()) list.add(t);
            }
        }
        return list;
    }

    private String getNextKey(List<String> keys, AtomicInteger index) {
        if (keys == null || keys.isEmpty()) throw new RuntimeException("API Key Listesi Boş!");
        int idx = Math.abs(index.getAndIncrement() % keys.size());
        return keys.get(idx);
    }

    // =========================================================
    // PUBLIC METHODS (ZİNCİRLEME MANTIK: GEMINI -> GROQ -> DEEPSEEK)
    // =========================================================

    public String generateContent(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            return "";
        }
        
        // 1. GEMINI (Primary)
        try {
            return sendRequestToGemini(prompt);
        } catch (Exception e1) {
            System.err.println("Gemini başarısız (" + e1.getMessage() + "), Groq deneniyor...");

            // 2. GROQ (Secondary)
            try {
                return sendRequestToGroq(prompt);
            } catch (Exception e2) {
                System.err.println("Groq başarısız (" + e2.getMessage() + "), DeepSeek deneniyor...");

                // 3. DEEPSEEK (Tertiary)
                try {
                    return sendRequestToDeepSeek(prompt);
                } catch (Exception e3) {
                    System.err.println("Tüm AI servisleri başarısız oldu: " + e3.getMessage());
                    throw new RuntimeException("AI servisine ulaşılamadı. Lütfen backend konsolunu kontrol edin.", e3);
                }
            }
        }
    }

    public Map<String, Object> translateCV(Object userCvData, String targetLang) {
        String languageName = targetLang.equalsIgnoreCase("en") ? "English" : targetLang;
        String jsonInput;
        try {
            jsonInput = objectMapper.writeValueAsString(userCvData);
        } catch (Exception e) {
            throw new RuntimeException("JSON Hatası: " + e.getMessage());
        }

        String prompt = String.format(
                "You are an expert CV translator. Translate the JSON values into %s. " +
                "STRICT RULES:\n" +
                "1) Do not change JSON structure. Only translate string values.\n" +
                "2) Keep technical terms (e.g., Java, Spring, AWS) and company names unchanged.\n" +
                "3) Do not modify id, email, phone, linkedinUrl or date fields.\n" +
                "4) Return ONLY valid JSON (no markdown, no backticks).\n\nINPUT_JSON:\n%s",
                languageName, jsonInput
        );

        String aiText = generateContent(prompt); // Ortak generateContent metodunu kullanır (Gemini -> Groq sırası)

        String cleaned = cleanPossibleCodeFences(aiText);
        try {
            return objectMapper.readValue(cleaned, Map.class);
        } catch (Exception e) {
            throw new RuntimeException("AI yanıtı JSON formatında değil: " + cleaned);
        }
    }

    // =========================================================
    // CORE: GEMINI REQUEST
    // =========================================================
    private String sendRequestToGemini(String prompt) {
        if (geminiKeys == null || geminiKeys.isEmpty()) throw new RuntimeException("Gemini keys yok");
        String safeModelName = geminiModel.startsWith("models/") ? geminiModel : "models/" + geminiModel;
        int maxAttempts = geminiKeys.size();

        Map<String, Object> part = Map.of("text", prompt);
        Map<String, Object> content = Map.of("parts", List.of(part));
        Map<String, Object> requestBody = Map.of("contents", List.of(content));

        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String key = getNextKey(geminiKeys, currentGeminiIndex);
            String apiUrl = UriComponentsBuilder.fromHttpUrl(geminiBaseUrl)
                    .pathSegment(safeModelName + ":generateContent")
                    .queryParam("key", key)
                    .build().toUriString();

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            try {
                ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, entity, String.class);
                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    return parseResponseSafe(response.getBody());
                }
            } catch (HttpClientErrorException.TooManyRequests e) {
                System.err.println("Gemini 429 - Key değişiyor: " + maskKey(key));
                continue;
            } catch (Exception e) {
                System.err.println("Gemini Hatası (" + maskKey(key) + "): " + e.getMessage());
            }
        }
        throw new RuntimeException("Tüm Gemini anahtarları tükendi.");
    }

    // =========================================================
    // CORE: GROQ REQUEST
    // =========================================================
    private String sendRequestToGroq(String prompt) {
        if (groqKeys == null || groqKeys.isEmpty()) throw new RuntimeException("Groq keys yok");
        int maxAttempts = groqKeys.size();

        Map<String, Object> message = Map.of("role", "user", "content", prompt);
        Map<String, Object> requestBody = Map.of(
                "model", groqModel,
                "messages", List.of(message),
                "temperature", 0.3
        );

        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String key = getNextKey(groqKeys, currentGroqIndex);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Authorization", "Bearer " + key);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            try {
                ResponseEntity<String> response = restTemplate.postForEntity(groqUrl, entity, String.class);
                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    return parseResponseSafe(response.getBody());
                }
            } catch (HttpClientErrorException.TooManyRequests e) {
                System.err.println("Groq 429 - Key değişiyor: " + maskKey(key));
                continue;
            } catch (Exception e) {
                System.err.println("Groq Hatası (" + maskKey(key) + "): " + e.getMessage());
            }
        }
        throw new RuntimeException("Tüm Groq anahtarları tükendi.");
    }

    // =========================================================
    // CORE: DEEPSEEK REQUEST
    // =========================================================
    private String sendRequestToDeepSeek(String prompt) {
        if (deepSeekKeys == null || deepSeekKeys.isEmpty()) throw new RuntimeException("DeepSeek keys yok");
        
        Map<String, Object> message = Map.of("role", "user", "content", prompt);
        Map<String, Object> requestBody = Map.of(
                "model", deepSeekModel,
                "messages", List.of(message)
        );

        String key = getNextKey(deepSeekKeys, currentDeepSeekIndex);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + key);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

        try {
            ResponseEntity<String> response = restTemplate.postForEntity(deepSeekUrl, entity, String.class);
            return parseResponseSafe(response.getBody());
        } catch (Exception e) {
            throw new RuntimeException("DeepSeek Hatası: " + e.getMessage());
        }
    }

    // =========================================================
    // HELPERS
    // =========================================================

    private String parseResponseSafe(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            // OpenAI / Groq / DeepSeek Format
            if (root.has("choices")) {
                return root.path("choices").get(0).path("message").path("content").asText();
            }
            // Gemini Format
            if (root.has("candidates")) {
                return root.path("candidates").get(0).path("content").path("parts").get(0).path("text").asText();
            }
            return responseBody;
        } catch (Exception e) {
            return responseBody;
        }
    }

    private String cleanPossibleCodeFences(String text) {
        if (text == null) return "";
        // Markdown JSON temizleme
        String cleaned = text.replaceAll("(?s)```json\\s*", "");
        cleaned = cleaned.replaceAll("(?s)```\\s*", "");
        return cleaned.trim();
    }

    private String maskKey(String key) {
        if (key == null || key.length() < 8) return "****";
        return key.substring(0, 4) + "..." + key.substring(key.length() - 4);
    }
}