package com.collect.ai.rag.dto;

import lombok.Data;

@Data
public class TtsGenerateRequest {
    private Long modelId;
    private String text;
    private String voice;
}