package com.collect.ai.rag.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.collect.ai.rag.dto.MusicAssistAllResponse;
import com.collect.ai.rag.dto.MusicAssistRequest;
import com.collect.ai.rag.dto.MusicAutoGenTaskRequest;
import com.collect.ai.rag.dto.MusicAutoGenTaskResponse;
import com.collect.ai.rag.dto.MusicAutoGenTaskRunResponse;
import com.collect.ai.rag.dto.MusicBatchDeleteRequest;
import com.collect.ai.rag.dto.MusicConfigRequest;
import com.collect.ai.rag.dto.MusicConfigResponse;
import com.collect.ai.rag.dto.MusicGenerateRequest;
import com.collect.ai.rag.dto.MusicGenerationResponse;
import com.collect.ai.rag.dto.MusicProtocolRequest;
import com.collect.ai.rag.dto.MusicProtocolResponse;
import com.collect.ai.rag.dto.MusicRenameRequest;
import com.collect.ai.rag.dto.MusicUpdateRequest;
import com.collect.ai.rag.service.MusicGenerationService;
import com.collect.ai.rag.service.MusicAutoGenTaskService;
import com.collect.ai.rag.service.MusicConfigService;
import com.collect.ai.rag.service.LyricsAlignService;
import com.collect.ai.rag.service.MusicProtocolService;
import com.collect.ai.rag.service.RagService;
import com.collect.common.exception.BizException;
import com.collect.common.result.R;
import com.collect.common.security.LoginUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Tag(name = "AI 音乐生成")
@RestController
@RequestMapping("/api/ai/music")
@RequiredArgsConstructor
public class MusicController {

    private final MusicGenerationService musicGenerationService;
    private final MusicConfigService musicConfigService;
    private final MusicProtocolService musicProtocolService;
    private final MusicAutoGenTaskService musicAutoGenTaskService;
    private final LyricsAlignService lyricsAlignService;
    private final RagService ragService;

    @Operation(summary = "提交音乐生成")
    @PostMapping("/generate")
    public R<MusicGenerationResponse> generate(@RequestBody MusicGenerateRequest request) {
        requireMusicPermission();
        return R.ok(musicGenerationService.generate(LoginUtils.getUserId(), request));
    }

    @Operation(summary = "分页查询音乐生成历史（favorite=true 仅返回已收藏曲目）")
    @GetMapping("/history")
    public R<IPage<MusicGenerationResponse>> history(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "15") long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String style,
            @RequestParam(required = false) Boolean favorite) {
        requireMusicPermission();
        return R.ok(musicGenerationService.page(LoginUtils.getUserId(), page, pageSize, keyword, style, favorite));
    }

    @Operation(summary = "查询单条生成记录（轮询生成中任务用）")
    @GetMapping("/history/{id}")
    public R<MusicGenerationResponse> detail(@PathVariable Long id) {
        requireMusicPermission();
        return R.ok(musicGenerationService.getRecord(id, LoginUtils.getUserId(), isAdmin()));
    }

    @Operation(summary = "AI 辅助生成歌词/风格描述/名称")
    @PostMapping("/assist")
    public R<String> assist(@RequestBody MusicAssistRequest request) {
        requireMusicPermission();
        return R.ok(ragService.generateMusicAssistText(
                request.getType(), request.getName(), request.getStyle(), request.getPrompt(), request.getLyrics(),
                request.getChatModelId()));
    }

    @Operation(summary = "AI 单独推荐歌曲时长")
    @PostMapping("/assist-duration")
    public R<Integer> assistDuration(@RequestBody MusicAssistRequest request) {
        requireMusicPermission();
        return R.ok(ragService.generateMusicDurationRecommend(
                request.getName(), request.getPrompt(), request.getLyrics(), request.getChatModelId()));
    }

    @Operation(summary = "AI 一键生成名称/风格描述/歌词")
    @PostMapping("/assist-all")
    public R<MusicAssistAllResponse> assistAll(@RequestBody MusicAssistRequest request) {
        requireMusicPermission();
        return R.ok(ragService.generateMusicAssistAll(
                request.getName(), request.getTheme(), request.getMood(), request.getInstrument(), request.getStyle(), request.getPrompt(), request.getLyrics(), request.getChatModelId()));
    }

    @Operation(summary = "播放生成音频（支持 Range 流式播放）")
    @GetMapping("/history/{id}/audio")
    public ResponseEntity<Resource> audio(
            @PathVariable Long id,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        requireMusicPermission();
        MusicGenerationService.AudioStream audio =
                musicGenerationService.getAudioStream(id, LoginUtils.getUserId(), isAdmin(), rangeHeader);
        // 不手动关闭流：Spring MVC 在响应体写完后才关闭，提前关闭会导致 IOException: closed
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(audio.contentType()));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                .filename("music_" + id + "." + audio.extension(), StandardCharsets.UTF_8)
                .build()
                .toString());
        headers.set(HttpHeaders.ACCEPT_RANGES, "bytes");
        headers.setContentLength(audio.contentLength());
        if (audio.rangeStart() != null) {
            headers.set(HttpHeaders.CONTENT_RANGE,
                    "bytes " + audio.rangeStart() + "-" + audio.rangeEnd() + "/" + audio.totalSize());
            return new ResponseEntity<>(new StreamingAudioResource(audio), headers, HttpStatus.PARTIAL_CONTENT);
        }
        return new ResponseEntity<>(new StreamingAudioResource(audio), headers, HttpStatus.OK);
    }

    @Operation(summary = "获取生成歌词文本")
    @GetMapping("/history/{id}/lyrics")
    public R<String> lyrics(@PathVariable Long id) {
        requireMusicPermission();
        return R.ok(musicGenerationService.getLyrics(id, LoginUtils.getUserId(), isAdmin()));
    }

    @Operation(summary = "歌词对齐（异步）：立即返回，后台按所选引擎对齐（whisperx=转写匹配/stars=歌声强制对齐，缺省用接口配置所选引擎）；轮询详情接口获取状态（alignStatus=ALIGNED/FAILED）")
    @PostMapping("/history/{id}/align-lyrics")
    public R<MusicGenerationResponse> alignLyrics(@PathVariable Long id,
                                                  @RequestParam(value = "engine", required = false) String engine) {
        requireMusicPermission();
        lyricsAlignService.submitAlign(id, LoginUtils.getUserId(), isAdmin(), engine);
        return R.ok(musicGenerationService.getRecord(id, LoginUtils.getUserId(), isAdmin()));
    }

    @Operation(summary = "默认对齐引擎：读取接口配置当前所选的歌词对齐引擎（whisperx/stars），供对齐时引擎选择弹窗默认值")
    @GetMapping("/align-default-engine")
    public R<String> alignDefaultEngine() {
        requireMusicPermission();
        return R.ok(lyricsAlignService.defaultEngine());
    }

    @Operation(summary = "重命名生成记录")
    @PutMapping("/history/{id}/name")
    public R<String> rename(@PathVariable Long id, @RequestBody MusicRenameRequest request) {
        requireMusicPermission();
        return R.ok(musicGenerationService.rename(id, LoginUtils.getUserId(), isAdmin(),
                request == null ? null : request.getName()));
    }

    @Operation(summary = "收藏/取消收藏曲目：已收藏的曲目禁止删除（单条/批量删除均拦截，需先取消收藏）")
    @PutMapping("/history/{id}/favorite")
    public R<MusicGenerationResponse> setFavorite(@PathVariable Long id, @RequestParam boolean favorite) {
        requireMusicPermission();
        return R.ok(musicGenerationService.setFavorite(id, LoginUtils.getUserId(), isAdmin(), favorite));
    }

    @Operation(summary = "编辑生成记录信息（名称/主题/情绪/风格/风格描述/歌词，不重新生成音频）")
    @PutMapping("/history/{id}")
    public R<MusicGenerationResponse> update(@PathVariable Long id, @RequestBody MusicUpdateRequest request) {
        requireMusicPermission();
        return R.ok(musicGenerationService.update(id, LoginUtils.getUserId(), isAdmin(), request));
    }

    @Operation(summary = "删除生成记录")
    @DeleteMapping("/history/{id}")
    public R<Void> delete(@PathVariable Long id) {
        requireMusicPermission();
        musicGenerationService.delete(id, LoginUtils.getUserId(), isAdmin());
        return R.ok();
    }

    @Operation(summary = "批量删除生成记录")
    @DeleteMapping("/history/batch")
    public R<Integer> deleteBatch(@RequestBody MusicBatchDeleteRequest request) {
        requireMusicPermission();
        return R.ok(musicGenerationService.batchDelete(
                request == null ? null : request.getIds(), LoginUtils.getUserId(), isAdmin()));
    }

    @Operation(summary = "读取音乐生成接口配置")
    @GetMapping("/config")
    public R<MusicConfigResponse> getConfig() {
        requireAdmin();
        return R.ok(musicConfigService.getConfig());
    }

    @Operation(summary = "更新音乐生成接口配置")
    @PutMapping("/config")
    public R<MusicConfigResponse> updateConfig(@RequestBody MusicConfigRequest request) {
        requireAdmin();
        return R.ok(musicConfigService.update(request));
    }

    @Operation(summary = "查询音乐生成协议档案")
    @GetMapping("/protocols")
    public R<List<MusicProtocolResponse>> listProtocols() {
        requireMusicPermission();
        return R.ok(musicProtocolService.listAll());
    }

    @Operation(summary = "创建音乐生成协议档案")
    @PostMapping("/protocols")
    public R<MusicProtocolResponse> createProtocol(@RequestBody MusicProtocolRequest request) {
        requireAdmin();
        return R.ok(musicProtocolService.create(request));
    }

    @Operation(summary = "更新音乐生成协议档案")
    @PutMapping("/protocols/{id}")
    public R<MusicProtocolResponse> updateProtocol(@PathVariable Long id,
                                                   @RequestBody MusicProtocolRequest request) {
        requireAdmin();
        return R.ok(musicProtocolService.update(id, request));
    }

    @Operation(summary = "删除音乐生成协议档案")
    @DeleteMapping("/protocols/{id}")
    public R<Void> deleteProtocol(@PathVariable Long id) {
        requireAdmin();
        musicProtocolService.delete(id);
        return R.ok();
    }

    @Operation(summary = "查询音乐自动生成任务列表")
    @GetMapping("/auto-gen-tasks")
    public R<List<MusicAutoGenTaskResponse>> listAutoGenTasks() {
        requireMusicPermission();
        return R.ok(musicAutoGenTaskService.list(LoginUtils.getUserId()));
    }

    @Operation(summary = "创建音乐自动生成任务")
    @PostMapping("/auto-gen-tasks")
    public R<MusicAutoGenTaskResponse> createAutoGenTask(@RequestBody MusicAutoGenTaskRequest request) {
        requireMusicPermission();
        return R.ok(musicAutoGenTaskService.create(LoginUtils.getUserId(), request));
    }

    @Operation(summary = "更新音乐自动生成任务")
    @PutMapping("/auto-gen-tasks/{id}")
    public R<MusicAutoGenTaskResponse> updateAutoGenTask(@PathVariable Long id,
                                                         @RequestBody MusicAutoGenTaskRequest request) {
        requireMusicPermission();
        return R.ok(musicAutoGenTaskService.update(id, LoginUtils.getUserId(), request));
    }

    @Operation(summary = "启用/停用音乐自动生成任务")
    @PutMapping("/auto-gen-tasks/{id}/toggle")
    public R<MusicAutoGenTaskResponse> toggleAutoGenTask(@PathVariable Long id, @RequestParam boolean enabled) {
        requireMusicPermission();
        return R.ok(musicAutoGenTaskService.toggle(id, LoginUtils.getUserId(), enabled));
    }

    @Operation(summary = "立即运行音乐自动生成任务")
    @PostMapping("/auto-gen-tasks/{id}/run")
    public R<MusicAutoGenTaskResponse> runAutoGenTask(@PathVariable Long id) {
        requireMusicPermission();
        return R.ok(musicAutoGenTaskService.runNow(id, LoginUtils.getUserId()));
    }

    @Operation(summary = "分页查询音乐自动生成任务运行记录")
    @GetMapping("/auto-gen-tasks/{id}/runs")
    public R<IPage<MusicAutoGenTaskRunResponse>> listAutoGenTaskRuns(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "15") long pageSize) {
        requireMusicPermission();
        return R.ok(musicAutoGenTaskService.pageRuns(id, LoginUtils.getUserId(), page, pageSize));
    }

    @Operation(summary = "删除音乐自动生成任务")
    @DeleteMapping("/auto-gen-tasks/{id}")
    public R<Void> deleteAutoGenTask(@PathVariable Long id) {
        requireMusicPermission();
        musicAutoGenTaskService.delete(id, LoginUtils.getUserId());
        return R.ok();
    }

    private void requireMusicPermission() {
        if (!LoginUtils.hasPermission("ai:music")) {
            throw new BizException("没有音乐生成操作权限");
        }
    }

    private void requireAdmin() {
        if (!isAdmin()) {
            throw new BizException("仅管理员可管理音乐生成接口配置");
        }
    }

    private boolean isAdmin() {
        return "admin".equals(LoginUtils.getLoginUser().getRoleCode());
    }

    /** 流式音频 Resource：报告确定的 Content-Length，供浏览器渐进播放与 Range 续传使用。 */
    private record StreamingAudioResource(MusicGenerationService.AudioStream audio) implements Resource {

        @Override
        public InputStream getInputStream() throws IOException {
            return audio.stream();
        }

        @Override
        public long contentLength() {
            return audio.contentLength();
        }

        @Override
        public long lastModified() {
            return 0L;
        }

        @Override
        public boolean exists() {
            return true;
        }

        @Override
        public boolean isReadable() {
            return true;
        }

        @Override
        public boolean isOpen() {
            return false;
        }

        @Override
        public URL getURL() throws IOException {
            throw new FileNotFoundException("流式资源没有 URL");
        }

        @Override
        public URI getURI() throws IOException {
            throw new FileNotFoundException("流式资源没有 URI");
        }

        @Override
        public File getFile() throws IOException {
            throw new FileNotFoundException("流式资源没有文件");
        }

        @Override
        public Resource createRelative(String relativePath) {
            throw new UnsupportedOperationException("流式资源不支持 createRelative");
        }

        @Override
        public String getFilename() {
            return null;
        }

        @Override
        public String getDescription() {
            return "streaming audio resource";
        }
    }
}
