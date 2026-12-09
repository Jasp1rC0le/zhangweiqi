package com.campusai.voice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

class VoiceTranscriptionServiceTest {
    HttpServer server;
    AtomicInteger calls = new AtomicInteger();
    String body;
    VoiceTranscriptionService service(int status, String response) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/audio/transcriptions", exchange -> {
            calls.incrementAndGet();body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] bytes=response.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);exchange.close();
        });server.start();
        return new VoiceTranscriptionService(RestClient.builder().baseUrl("http://127.0.0.1:"+server.getAddress().getPort()).build(),new ObjectMapper(),true,
                Clock.fixed(Instant.parse("2026-11-06T06:00:00Z"), ZoneOffset.UTC));
    }
    static byte[] wav(int seconds, boolean silent) {
        byte[] data=new byte[44+32000*seconds];var b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(data.length-8).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
        b.putInt(16).putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data.length-44);
        while(b.hasRemaining()) b.putShort(silent?(short)0:(short)1000);
        return data;
    }
    @AfterEach void close(){if(server!=null)server.stop(0);}
    @Test void transcribesActualMultipartOnceWithoutRewritingText() throws Exception {
        var s=service(200,"{\"text\":\"明天下午三点半的课程？\"}");
        assertThat(s.transcribe(1L,VoiceTranscriptionService.CONSENT,wav(1,false))).isEqualTo("明天下午三点半的课程？");
        assertThat(calls.get()).isEqualTo(1);assertThat(body).contains("glm-asr-2512","name=\"stream\"","voice.wav","RIFF");
    }
    @Test void rejectsMissingConsentAndAnonymousBeforeProvider() throws Exception {
        var s=service(200,"{}");
        assertThatThrownBy(()->s.transcribe(null,VoiceTranscriptionService.CONSENT,wav(1,false))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->s.transcribe(1L,"browser-v1",wav(1,false))).isInstanceOf(ResponseStatusException.class);
        assertThat(calls.get()).isZero();
    }
    @Test void validatesHeaderDurationAndSilenceBeforeProvider() throws Exception {
        var s=service(200,"{}");
        for(byte[] data:new byte[][]{new byte[10],wav(31,false),wav(1,true)})
            assertThatThrownBy(()->s.transcribe(1L,VoiceTranscriptionService.CONSENT,data)).isInstanceOf(ResponseStatusException.class);
        byte[] malformed=wav(1,false);malformed[24]=0;
        assertThatThrownBy(()->s.transcribe(1L,VoiceTranscriptionService.CONSENT,malformed)).isInstanceOf(ResponseStatusException.class);
        assertThat(calls.get()).isZero();
    }
    @Test void validatesExactly30SecondsAndRejectsTrailingOrForgedLength() {
        assertThatCode(()->VoiceTranscriptionService.validateWav(wav(30,false))).doesNotThrowAnyException();
        byte[] bad=wav(1,false);bad[40]=1;
        assertThatThrownBy(()->VoiceTranscriptionService.validateWav(bad)).isInstanceOf(ResponseStatusException.class);
    }
    @Test void rateLimitsPerUserWithoutBreakingOtherUsers() throws Exception {
        var s=service(200,"{\"text\":\"你好\"}");
        for(int i=0;i<12;i++)s.transcribe(1L,VoiceTranscriptionService.CONSENT,wav(1,false));
        assertThatThrownBy(()->s.transcribe(1L,VoiceTranscriptionService.CONSENT,wav(1,false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,ex->assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(s.transcribe(2L,VoiceTranscriptionService.CONSENT,wav(1,false))).isEqualTo("你好");assertThat(calls.get()).isEqualTo(13);
    }
    @Test void upstreamFailureIsSanitizedAndDoesNotRetry() throws Exception {
        var s=service(503,"secret-provider-debug");
        assertThatThrownBy(()->s.transcribe(1L,VoiceTranscriptionService.CONSENT,wav(1,false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,ex->assertThat(ex.getReason()).doesNotContain("secret").contains("暂时未连接"));
        assertThat(calls.get()).isEqualTo(1);
    }
    @Test void emptyTranscriptsAreNotSuccessfulQuestions() throws Exception {
        var s=service(200,"{\"text\":\" \"}");
        assertThatThrownBy(()->s.transcribe(1L,VoiceTranscriptionService.CONSENT,wav(1,false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,ex->assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
    }
    @Test void missingProviderKeyDisablesCapability() {
        assertThat(new VoiceTranscriptionService("",new ObjectMapper()).capabilities().get("available")).isEqualTo(false);
    }
}
