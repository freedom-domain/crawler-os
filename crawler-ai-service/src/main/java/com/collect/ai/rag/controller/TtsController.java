package com.collect.ai.rag.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.collect.ai.rag.dto.TtsGenerateRequest;
import com.collect.ai.rag.dto.TtsGenerationResponse;
import com.collect.ai.rag.service.TtsGenerationService;
import com.collect.common.exception.BizException;
import com.collect.common.result.R;
import com.collect.common.security.LoginUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

@Tag(name = "AI 语音合成")
@RestController
@RequestMapping("/api/ai/tts")
@RequiredArgsConstructor
public class TtsController {

    private final TtsGenerationService ttsGenerationService;

    @Operation(summary = "提交语音合成")
    @PostMapping("/generate")
    public R<TtsGenerationResponse> generate(@RequestBody TtsGenerateRequest request) {
        requireTtsPermission();
        return R.ok(ttsGenerationService.generate(LoginUtils.getUserId(), request));
    }

    @Operation(summary = "分页查询语音合成历史")
    @GetMapping("/history")
    public R<IPage<TtsGenerationResponse>> history(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "15") long pageSize,
            @RequestParam(required = false) String keyword) {
        requireTtsPermission();
        return R.ok(ttsGenerationService.page(LoginUtils.getUserId(), page, pageSize, keyword));
    }

    @Operation(summary = "播放合成音频")
    @GetMapping("/history/{id}/audio")
    public ResponseEntity<InputStreamResource> audio(@PathVariable Long id) {
        requireTtsPermission();
        TtsGenerationService.AudioAsset asset =
                ttsGenerationService.getAudio(id, LoginUtils.getUserId(), isAdmin());
        // 不手动关闭流：Spring MVC 在响应体写完后才关闭，提前关闭会导致 IOException: closed
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename("tts_" + id + "." + asset.extension(), StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .contentType(MediaType.parseMediaType(asset.contentType()))
                .body(new InputStreamResource(new ByteArrayInputStream(asset.bytes())));
    }

    @Operation(summary = "删除合成记录")
    @DeleteMapping("/history/{id}")
    public R<Void> delete(@PathVariable Long id) {
        requireTtsPermission();
        ttsGenerationService.delete(id, LoginUtils.getUserId(), isAdmin());
        return R.ok();
    }

    private void requireTtsPermission() {
        if (!LoginUtils.hasPermission("ai:tts")) {
            throw new BizException("没有语音合成操作权限");
        }
    }

    private boolean isAdmin() {
        return "admin".equals(LoginUtils.getLoginUser().getRoleCode());
    }
}