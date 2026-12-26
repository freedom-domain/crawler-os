package com.collect.ai.rag.dto;

import lombok.Data;

@Data
public class AsrModelRequest {
    private String name;
    private Long providerId;
    private String asrProvider;
    private String asrBaseUrl;
    private String asrModel;
    private String apiKey;
    private Boolean clearApiKey;
}
