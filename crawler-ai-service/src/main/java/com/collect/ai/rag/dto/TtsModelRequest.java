package com.collect.ai.rag.dto;

import lombok.Data;

@Data
public class TtsModelRequest {
    private String name;
    private Long providerId;
    private String ttsProvider;
    private String ttsBaseUrl;
    private String ttsModel;
    private String apiKey;
    private Boolean clearApiKey;
}
