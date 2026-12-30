package com.collect.ai.rag.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

public final class ModelProviderDtos {

    private ModelProviderDtos() {}

    @Data
    public static class Request {
        private String name;
        private String providerType;
        private String baseUrl;
        private String apiKey;
        private Boolean clearApiKey;
        private String remark;
    }

    @Data
    public static class Response {
        @JsonSerialize(using = ToStringSerializer.class)
        private Long id;
        private String name;
        private String providerType;
        private String baseUrl;
        private boolean apiKeyConfigured;
        private String remark;
        private int chatModelCount;
        private int vectorModelCount;
        private int rerankModelCount;
        private int ttsModelCount;
        private int asrModelCount;
        private int musicModelCount;
    }
}
