package com.collect.ai.rag.dto;

import lombok.Data;

import java.util.List;

/** 音乐生成记录批量删除请求。 */
@Data
public class MusicBatchDeleteRequest {
    private List<Long> ids;
}