package com.collect.finance.service;

import com.collect.common.exception.BizException;

/**
 * 同步任务被用户取消时抛出：调用方在每次分段请求前后检查线程中断标志，
 * 捕获到该异常应立即中止剩余分段。
 */
public class SyncTaskCancelledException extends BizException {

    public SyncTaskCancelledException(String msg) {
        super(msg);
    }
}
