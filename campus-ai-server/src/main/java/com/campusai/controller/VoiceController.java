package com.campusai.controller;

import com.campusai.voice.VoiceTranscriptionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/voice")
public class VoiceController {
    private final VoiceTranscriptionService voice;
    public VoiceController(VoiceTranscriptionService voice) { this.voice = voice; }

    @GetMapping("/capabilities")
    public ResponseEntity<?> capabilities(@RequestAttribute("currentUserId") Long user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(voice.capabilities());
    }

    @PostMapping(value = "/transcriptions", consumes = "audio/wav")
    public ResponseEntity<?> transcribe(@RequestAttribute("currentUserId") Long user,
            @RequestHeader(value = "X-Voice-Consent", required = false) String consent,
            HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > VoiceTranscriptionService.MAX_BYTES)
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "语音最长30秒，请分次输入");
        // Raw bounded input avoids multipart spooling to disk, including malformed requests.
        byte[] audio = request.getInputStream().readNBytes(VoiceTranscriptionService.MAX_BYTES + 1);
        if (audio.length > VoiceTranscriptionService.MAX_BYTES)
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "语音最长30秒，请分次输入");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("text", voice.transcribe(user, consent, audio)));
    }
}
