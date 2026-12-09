package com.campusai.voice;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/** Transient, authenticated speech transcription. Neither audio nor transcripts are persisted/logged. */
@Service
public class VoiceTranscriptionService {
    public static final int MAX_SECONDS = 30;
    public static final int MAX_BYTES = 44 + 16000 * 2 * MAX_SECONDS;
    public static final String CONSENT = "glm-asr-v1";
    private final RestClient client;
    private final ObjectMapper json;
    private final boolean configured;
    private final Clock clock;
    private final Map<Long, Window> windows = new HashMap<>();
    private int inFlight;
    private static final class Window {
        long minute, day;
        int minuteCalls, dayCalls;
        boolean busy;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public VoiceTranscriptionService(@Value("${app.ai.glm.api-key:}") String key, ObjectMapper json) {
        this(restClient(key), json, key != null && !key.isBlank(), Clock.systemUTC());
    }

    VoiceTranscriptionService(RestClient client, ObjectMapper json, boolean configured, Clock clock) {
        this.client = client; this.json = json; this.configured = configured; this.clock = clock;
    }

    private static RestClient restClient(String key) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(25));
        // Fixed official destination: a chat proxy configuration must never receive voice recordings.
        return RestClient.builder().baseUrl("https://open.bigmodel.cn/api/paas/v4")
                .requestFactory(factory).defaultHeader("Authorization", "Bearer " + (key == null ? "" : key)).build();
    }

    public Map<String, Object> capabilities() {
        return Map.of("available", configured, "provider", "智谱", "consentVersion", CONSENT,
                "maxSeconds", MAX_SECONDS, "format", "pcm_s16le_16000_mono");
    }

    public String transcribe(Long userId, String consent, byte[] audio) {
        if (userId == null || userId <= 0) throw error(HttpStatus.UNAUTHORIZED, "请先登录再使用语音");
        if (!CONSENT.equals(consent)) throw error(HttpStatus.BAD_REQUEST, "请先确认语音处理说明");
        if (!configured) throw error(HttpStatus.SERVICE_UNAVAILABLE, "语音服务暂不可用，请稍后重试");
        validateWav(audio);
        reserve(userId);
        try {
            var form = new LinkedMultiValueMap<String, Object>();
            form.add("model", "glm-asr-2512");
            form.add("stream", "false");
            form.add("file", new ByteArrayResource(audio) {
                @Override public String getFilename() { return "voice.wav"; }
            });
            String response = client.post().uri("/audio/transcriptions")
                    .contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().body(String.class);
            if (response == null || response.length() > 32000) throw error(HttpStatus.BAD_GATEWAY, "语音识别返回异常，请重试");
            String text = json.readTree(response).path("text").asText("").strip();
            if (text.isBlank()) throw error(HttpStatus.UNPROCESSABLE_ENTITY, "没有听清，请靠近麦克风再试一次");
            if (text.length() > 2000) throw error(HttpStatus.BAD_GATEWAY, "语音识别返回异常，请重试");
            return text;
        } catch (RestClientException | tools.jackson.core.JacksonException ex) {
            // Never forward upstream payloads, credentials, audio, or exception details to users/logs.
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "语音服务暂时未连接，请重试；录音没有发送为问题");
        } finally {
            release(userId);
        }
    }

    static void validateWav(byte[] data) {
        if (data == null || data.length < 44 + 9600 || data.length > MAX_BYTES)
            throw error(HttpStatus.BAD_REQUEST, "请录制0.3至30秒语音");
        var b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (!tag(data, 0, "RIFF") || b.getInt(4) != data.length - 8 || !tag(data, 8, "WAVE")
                || !tag(data, 12, "fmt ") || b.getInt(16) != 16 || b.getShort(20) != 1
                || b.getShort(22) != 1 || b.getInt(24) != 16000 || b.getInt(28) != 32000
                || b.getShort(32) != 2 || b.getShort(34) != 16 || !tag(data, 36, "data")
                || b.getInt(40) != data.length - 44 || (data.length - 44) % 2 != 0)
            throw error(HttpStatus.BAD_REQUEST, "录音格式不完整，请重新录制");
        double power = 0;
        for (int i = 44; i < data.length; i += 2) { double v = b.getShort(i) / 32768.0; power += v * v; }
        if (Math.sqrt(power / ((data.length - 44) / 2)) < 0.0003)
            throw error(HttpStatus.UNPROCESSABLE_ENTITY, "没有听到声音，请检查麦克风后重试");
    }

    private static boolean tag(byte[] bytes, int offset, String text) {
        return text.equals(new String(bytes, offset, 4, StandardCharsets.US_ASCII));
    }

    private synchronized void reserve(Long user) {
        long now = clock.millis(), day = now / 86400000, minute = now / 60000;
        windows.entrySet().removeIf(e -> !e.getValue().busy && e.getValue().day != day);
        if (inFlight >= 6 || (!windows.containsKey(user) && windows.size() >= 10000))
            throw error(HttpStatus.TOO_MANY_REQUESTS, "语音服务繁忙，请稍后重试");
        Window w = windows.computeIfAbsent(user, id -> new Window());
        if (w.day != day) { w.day = day; w.dayCalls = 0; }
        if (w.minute != minute) { w.minute = minute; w.minuteCalls = 0; }
        if (w.busy) throw error(HttpStatus.TOO_MANY_REQUESTS, "上一段语音仍在识别，请稍等");
        if (w.minuteCalls >= 12) throw error(HttpStatus.TOO_MANY_REQUESTS, "语音使用过快，请一分钟后再试");
        if (w.dayCalls >= 120) throw error(HttpStatus.TOO_MANY_REQUESTS, "今日语音次数已用完，请用键盘输入");
        w.busy = true; w.minuteCalls++; w.dayCalls++; inFlight++;
    }

    private synchronized void release(Long user) { windows.get(user).busy = false; inFlight--; }
    private static ResponseStatusException error(HttpStatus status, String text) { return new ResponseStatusException(status, text); }
}
