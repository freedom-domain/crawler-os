package com.collect.finance.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量历史行情同步请求：标的来自目录查询结果里勾选的行。
 * 基金需要 fundType（ONSHORE/OFFSHORE），股票只需要 code。
 */
@Data
public class HistorySyncBatchRequest {

    /** 单次批量任务的标的上限，避免一次勾选过大范围压垮行情接口 */
    public static final int MAX_ITEMS = 1000;

    @NotBlank
    private String instrumentType;

    @Valid
    @NotEmpty(message = "请至少选择一个标的")
    @Size(max = MAX_ITEMS, message = "单次批量同步最多 1000 个标的，请缩小范围")
    private List<Item> items;

    @Data
    public static class Item {

        /** 基金标的的基金类型；股票标的留空 */
        private String fundType;

        @NotBlank
        private String code;
    }
}
