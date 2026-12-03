package com.collect.finance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.collect.common.exception.BizException;
import com.collect.finance.dto.HistorySyncBatchRequest;
import com.collect.finance.dto.HistorySyncTaskItemResponse;
import com.collect.finance.dto.HistorySyncTaskResponse;
import com.collect.finance.entity.HistorySyncTask;
import com.collect.finance.entity.HistorySyncTaskItem;
import com.collect.finance.entity.FundCatalog;
import com.collect.finance.mapper.FundCatalogMapper;
import com.collect.finance.mapper.HistorySyncTaskItemMapper;
import com.collect.finance.mapper.HistorySyncTaskMapper;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

@Service
public class HistorySyncTaskService {

    private static final Set<String> INSTRUMENT_TYPES = Set.of("FUND", "STOCK");
    private static final Set<String> FUND_TYPES = Set.of("ONSHORE", "OFFSHORE");
    private static final Set<String> ACTIVE_STATUSES = Set.of("PENDING", "RUNNING", "CANCELLING");
    /** 标的（条目）状态，用于同步记录里的状态筛选；任务级状态不在此列 */
    private static final Set<String> ITEM_STATUSES = Set.of("PENDING", "RUNNING", "SUCCESS", "FAILED", "CANCELLED");

    private final HistorySyncTaskMapper taskMapper;
    private final HistorySyncTaskItemMapper itemMapper;
    private final FundCatalogMapper fundCatalogMapper;
    private final HistorySyncTaskRunner runner;

    public HistorySyncTaskService(HistorySyncTaskMapper taskMapper,
                                  HistorySyncTaskItemMapper itemMapper,
                                  FundCatalogMapper fundCatalogMapper,
                                  HistorySyncTaskRunner runner) {
        this.taskMapper = taskMapper;
        this.itemMapper = itemMapper;
        this.fundCatalogMapper = fundCatalogMapper;
        this.runner = runner;
    }

    public synchronized HistorySyncTaskResponse start(String rawInstrumentType) {
        String instrumentType = normalizeInstrumentType(rawInstrumentType);
        ensureNoActiveTask(instrumentType);
        return launchTask(instrumentType, null, "FUND".equals(instrumentType)
                ? taskId -> itemMapper.insertFundItems(taskId)
                : taskId -> itemMapper.insertStockItems(taskId));
    }

    /**
     * 单个基金的完整历史行情同步：走与全量同步完全相同的任务与执行逻辑
     * （先补档案、按配置跨度分段、已覆盖则跳过、可取消/继续/重试），只是任务只包含这一只基金。
     */
    public synchronized HistorySyncTaskResponse startFund(String rawFundType, String rawCode) {
        String fundType = rawFundType == null ? "" : rawFundType.trim().toUpperCase(Locale.ROOT);
        if (!FUND_TYPES.contains(fundType)) {
            throw new BizException("基金类型仅支持 ONSHORE 或 OFFSHORE");
        }
        String code = rawCode == null ? "" : rawCode.trim();
        if (code.isEmpty()) {
            throw new BizException("请填写基金代码");
        }
        if (fundCatalogMapper.selectCount(new LambdaQueryWrapper<FundCatalog>()
                .eq(FundCatalog::getFundType, fundType)
                .eq(FundCatalog::getCode, code)) == 0) {
            throw new BizException("基金目录中没有该基金，请先同步基金目录");
        }
        ensureNoActiveTask("FUND");
        return launchTask("FUND", null, taskId -> itemMapper.insertSingleFundItem(taskId, fundType, code));
    }

    /**
     * 批量历史行情同步：标的来自目录查询结果里勾选的行（基金带 fundType，股票只带 code）。
     * 与全量同步共用同一套任务与执行逻辑，只是写入任务的标的限定为请求里的这批；
     * 请求中不在目录里的标的会被跳过，全部都不在时直接报错，不落空任务。
     */
    public synchronized HistorySyncTaskResponse startBatch(HistorySyncBatchRequest request) {
        String instrumentType = normalizeInstrumentType(request.getInstrumentType());
        List<HistorySyncBatchRequest.Item> items = normalizeBatchItems(instrumentType, request.getItems());
        if (items.isEmpty()) {
            throw new BizException("请至少选择一个标的");
        }
        if (items.size() > HistorySyncBatchRequest.MAX_ITEMS) {
            throw new BizException("单次批量同步最多 " + HistorySyncBatchRequest.MAX_ITEMS + " 个标的，请缩小范围");
        }
        boolean fund = "FUND".equals(instrumentType);
        long matched = fund ? itemMapper.countBatchFundItems(items) : itemMapper.countBatchStockItems(items);
        if (matched == 0) {
            throw new BizException("所选标的均不在" + (fund ? "基金" : "股票") + "目录中，请先同步目录");
        }
        ensureNoActiveTask(instrumentType);
        String scopeMessage = matched == items.size()
                ? "批量同步：所选 " + items.size() + " 个标的"
                : "批量同步：所选 " + items.size() + " 个标的，目录中匹配 " + matched
                        + " 个（其余不在目录中，已跳过）";
        return launchTask(instrumentType, scopeMessage, fund
                ? taskId -> itemMapper.insertBatchFundItems(taskId, items)
                : taskId -> itemMapper.insertBatchStockItems(taskId, items));
    }

    /** 批量标的：去重、去掉空代码，基金必须带 ONSHORE/OFFSHORE；股票忽略 fundType */
    private List<HistorySyncBatchRequest.Item> normalizeBatchItems(String instrumentType,
                                                                   List<HistorySyncBatchRequest.Item> rawItems) {
        List<HistorySyncBatchRequest.Item> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (HistorySyncBatchRequest.Item raw : rawItems) {
            if (raw == null) {
                continue;
            }
            String code = raw.getCode() == null ? "" : raw.getCode().trim();
            if (code.isEmpty()) {
                continue;
            }
            String fundType = "";
            if ("FUND".equals(instrumentType)) {
                fundType = raw.getFundType() == null ? "" : raw.getFundType().trim().toUpperCase(Locale.ROOT);
                if (!FUND_TYPES.contains(fundType)) {
                    throw new BizException("基金类型仅支持 ONSHORE 或 OFFSHORE");
                }
            }
            if (!seen.add(fundType + ":" + code)) {
                continue;
            }
            HistorySyncBatchRequest.Item item = new HistorySyncBatchRequest.Item();
            item.setFundType(fundType.isEmpty() ? null : fundType);
            item.setCode(code);
            items.add(item);
        }
        return items;
    }

    /** 同步类型规范化：与全量、批量、查询入口共用同一份校验 */
    private String normalizeInstrumentType(String rawInstrumentType) {
        String instrumentType = rawInstrumentType == null ? "" : rawInstrumentType.trim().toUpperCase(Locale.ROOT);
        if (!INSTRUMENT_TYPES.contains(instrumentType)) {
            throw new BizException("同步类型仅支持 FUND 或 STOCK");
        }
        return instrumentType;
    }

    /** 建任务 → 按范围写入标的 → 提交异步执行；全量、单标的与批量共用同一条流程 */
    private HistorySyncTaskResponse launchTask(String instrumentType, String scopeMessage,
                                               Function<Long, Integer> itemInserter) {
        HistorySyncTask task = new HistorySyncTask();
        task.setInstrumentType(instrumentType);
        task.setStatus("PENDING");
        task.setTotalCount(0);
        task.setFinishedCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setCreatedAt(LocalDateTime.now());
        taskMapper.insert(task);

        int total = itemInserter.apply(task.getId());
        task.setTotalCount(total);
        if (total == 0) {
            task.setStatus("COMPLETED");
            task.setCompletedAt(LocalDateTime.now());
        }
        if (scopeMessage != null) {
            task.setMessage(scopeMessage);
        }
        taskMapper.updateById(task);

        if (total > 0) {
            try {
                runner.executeAsync(task.getId());
            } catch (RejectedExecutionException exception) {
                failUnsubmittedTask(task);
            }
        }
        return get(task.getId(), null, null, 1, 10);
    }

    /** 同一类型同时只允许一个历史行情同步任务，避免叠加请求压垮行情接口 */
    private void ensureNoActiveTask(String instrumentType) {
        long activeCount = taskMapper.selectCount(new LambdaQueryWrapper<HistorySyncTask>()
                .eq(HistorySyncTask::getInstrumentType, instrumentType)
                .in(HistorySyncTask::getStatus, ACTIVE_STATUSES));
        if (activeCount > 0) {
            throw new BizException("该类型已有历史行情同步任务正在执行");
        }
    }

    public HistorySyncTaskResponse get(long id, String rawStatus, String rawKeyword, int rawPage, int rawPageSize) {
        HistorySyncTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException("历史行情同步任务不存在");
        }
        return toResponse(task, rawStatus, rawKeyword, rawPage, rawPageSize);
    }

    public HistorySyncTaskResponse cancel(long id, String rawStatus, String rawKeyword, int rawPage, int rawPageSize) {
        HistorySyncTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException("历史行情同步任务不存在");
        }
        if ("PENDING".equals(task.getStatus()) && taskMapper.cancelPending(id) == 1) {
            itemMapper.cancelPendingItems(id);
            return get(id, rawStatus, rawKeyword, rawPage, rawPageSize);
        }
        if (taskMapper.requestCancellation(id) == 1) {
            // 立即中断正在执行的同步（进行中的请求/分段循环马上停止）
            runner.requestCancellation(id);
            return get(id, rawStatus, rawKeyword, rawPage, rawPageSize);
        }
        task = taskMapper.selectById(id);
        if (task != null && ("CANCELLING".equals(task.getStatus()) || "CANCELLED".equals(task.getStatus()))) {
            return toResponse(task, rawStatus, rawKeyword, rawPage, rawPageSize);
        }
        throw new BizException("历史行情同步任务已结束，无法取消");
    }

    /**
     * 继续已结束的同步任务：只补尚未同步的标的（等待中、已取消、中断残留），
     * 已失败的标的保持失败不重跑，需要重跑失败标的请用重试。
     */
    public synchronized HistorySyncTaskResponse resume(long id, String rawStatus, String rawKeyword,
                                                       int rawPage, int rawPageSize) {
        return restartTask(id, RestartScope.UNSTARTED_ONLY, rawStatus, rawKeyword, rawPage, rawPageSize);
    }

    /**
     * 重试已结束的同步任务：除已成功外的标的全部重新开始（含已失败的），
     * 已成功的标的保持不变。
     */
    public synchronized HistorySyncTaskResponse retry(long id, String rawStatus, String rawKeyword,
                                                      int rawPage, int rawPageSize) {
        return restartTask(id, RestartScope.ALL_UNSUCCESSFUL, rawStatus, rawKeyword, rawPage, rawPageSize);
    }

    /**
     * 继续与重试的共用流程：先按范围把标的恢复为待处理，再条件更新任务状态并重新提交。
     * 两条语句都带状态条件，重复点击只有一个能启动。
     */
    private HistorySyncTaskResponse restartTask(long id, RestartScope scope, String rawStatus, String rawKeyword,
                                                int rawPage, int rawPageSize) {
        HistorySyncTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException("历史行情同步任务不存在");
        }
        if (ACTIVE_STATUSES.contains(task.getStatus())) {
            throw new BizException("历史行情同步任务正在执行，无需" + (scope == RestartScope.ALL_UNSUCCESSFUL ? "重试" : "继续"));
        }
        ensureNoActiveTask(task.getInstrumentType());
        if (scope == RestartScope.ALL_UNSUCCESSFUL) {
            itemMapper.resetUnsuccessfulItems(id);
            if (taskMapper.requestRetry(id) != 1) {
                throw new BizException("该任务没有需要重试的标的，全部标的均已成功");
            }
        } else {
            itemMapper.resetUnstartedItems(id);
            if (taskMapper.requestResume(id) != 1) {
                throw new BizException("该任务没有待同步的标的，失败标的请使用重试");
            }
        }
        try {
            runner.executeAsync(id);
        } catch (RejectedExecutionException exception) {
            failUnsubmittedRestartedTask(id, "同步任务队列已满，请稍后重试");
        }
        return get(id, rawStatus, rawKeyword, rawPage, rawPageSize);
    }

    /**
     * 强制继续卡死的活动任务：状态仍是等待中/同步中/正在取消，但工作线程已经不存在
     * （线程异常退出、提交后从未执行）时，先把它落为失败，再走常规继续流程。
     * 仍有工作线程在跑时拒绝，避免同一任务被两个线程同时处理。
     */
    public synchronized HistorySyncTaskResponse forceResume(long id, String rawStatus, String rawKeyword,
                                                            int rawPage, int rawPageSize) {
        HistorySyncTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException("历史行情同步任务不存在");
        }
        if (!ACTIVE_STATUSES.contains(task.getStatus())) {
            return restartTask(id, RestartScope.UNSTARTED_ONLY, rawStatus, rawKeyword, rawPage, rawPageSize);
        }
        if (runner.hasLiveWorker(id)) {
            throw new BizException("历史行情同步任务正在执行，无需强制继续");
        }
        if (taskMapper.markStuckTaskInterrupted(id) != 1) {
            throw new BizException("任务状态已变化，请刷新后重试");
        }
        return restartTask(id, RestartScope.UNSTARTED_ONLY, rawStatus, rawKeyword, rawPage, rawPageSize);
    }

    /** 重新排队范围：只补未同步的，还是除已成功外全部重新开始 */
    private enum RestartScope {
        UNSTARTED_ONLY,
        ALL_UNSUCCESSFUL
    }

    public HistorySyncTaskResponse latest(String rawInstrumentType, String rawStatus, String rawKeyword,
                                          int rawPage, int rawPageSize) {
        String instrumentType = normalizeInstrumentType(rawInstrumentType);
        HistorySyncTask task = taskMapper.selectOne(new LambdaQueryWrapper<HistorySyncTask>()
                .eq(HistorySyncTask::getInstrumentType, instrumentType)
                .orderByDesc(HistorySyncTask::getId)
                .last("LIMIT 1"));
        return task == null ? null : toResponse(task, rawStatus, rawKeyword, rawPage, rawPageSize);
    }

    public void markSubmissionFailure(long taskId, String message) {
        HistorySyncTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        itemMapper.update(null, new LambdaUpdateWrapper<HistorySyncTaskItem>()
                .eq(HistorySyncTaskItem::getTaskId, taskId)
                .set(HistorySyncTaskItem::getStatus, "FAILED")
                .set(HistorySyncTaskItem::getMessage, message)
                .set(HistorySyncTaskItem::getFinishedAt, LocalDateTime.now()));
        task.setStatus("FAILED");
        task.setFinishedCount(task.getTotalCount());
        task.setFailedCount(task.getTotalCount());
        task.setMessage(message);
        task.setCompletedAt(LocalDateTime.now());
        taskMapper.updateById(task);
    }

    private void failUnsubmittedTask(HistorySyncTask task) {
        markSubmissionFailure(task.getId(), "同步任务队列已满，请稍后重试");
        task.setStatus("FAILED");
    }

    /**
     * 继续/重试时任务已有一部分成功条目，只把重新排队的标的标记为失败，不覆盖已完成的部分。
     */
    private void failUnsubmittedRestartedTask(long taskId, String message) {
        itemMapper.update(null, new LambdaUpdateWrapper<HistorySyncTaskItem>()
                .eq(HistorySyncTaskItem::getTaskId, taskId)
                .eq(HistorySyncTaskItem::getStatus, "PENDING")
                .set(HistorySyncTaskItem::getStatus, "FAILED")
                .set(HistorySyncTaskItem::getMessage, message)
                .set(HistorySyncTaskItem::getFinishedAt, LocalDateTime.now()));
        HistorySyncTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        task.setStatus("FAILED");
        task.setFinishedCount(task.getTotalCount());
        task.setFailedCount(task.getTotalCount() - task.getSuccessCount());
        task.setMessage(message);
        task.setCompletedAt(LocalDateTime.now());
        taskMapper.updateById(task);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedTasks() {
        List<HistorySyncTask> activeTasks = taskMapper.selectList(new LambdaQueryWrapper<HistorySyncTask>()
                .in(HistorySyncTask::getStatus, ACTIVE_STATUSES));
        for (HistorySyncTask task : activeTasks) {
            if ("CANCELLING".equals(task.getStatus())) {
                itemMapper.cancelPendingItems(task.getId());
                itemMapper.cancelRunningItems(task.getId());
                taskMapper.finishCancellation(task.getId());
                continue;
            }
            itemMapper.update(null, new LambdaUpdateWrapper<HistorySyncTaskItem>()
                    .eq(HistorySyncTaskItem::getTaskId, task.getId())
                    .in(HistorySyncTaskItem::getStatus, "PENDING", "RUNNING")
                    .set(HistorySyncTaskItem::getStatus, "FAILED")
                    .set(HistorySyncTaskItem::getMessage, "Finance 服务重启时任务中断")
                    .set(HistorySyncTaskItem::getFinishedAt, LocalDateTime.now()));
            task.setStatus("FAILED");
            task.setFinishedCount(task.getTotalCount());
            task.setFailedCount(task.getTotalCount() - task.getSuccessCount());
            task.setMessage("Finance 服务重启时任务中断");
            task.setCompletedAt(LocalDateTime.now());
            taskMapper.updateById(task);
        }
    }

    private HistorySyncTaskResponse toResponse(HistorySyncTask task, String rawStatus, String rawKeyword,
                                               int rawPage, int rawPageSize) {
        int page = Math.max(rawPage, 1);
        int pageSize = Math.min(Math.max(rawPageSize, 1), 100);
        long offset = (long) (page - 1) * pageSize;
        String status = normalizeItemStatus(rawStatus);
        String keyword = normalizeKeyword(rawKeyword);
        HistorySyncTaskResponse response = new HistorySyncTaskResponse();
        response.setId(task.getId());
        response.setInstrumentType(task.getInstrumentType());
        response.setStatus(task.getStatus());
        response.setTotalCount(task.getTotalCount());
        response.setFinishedCount(task.getFinishedCount());
        response.setSuccessCount(task.getSuccessCount());
        response.setFailedCount(task.getFailedCount());
        response.setCancelledCount(itemMapper.countCancelledByTaskId(task.getId()));
        response.setCreatedAt(task.getCreatedAt());
        response.setStartedAt(task.getStartedAt());
        response.setCompletedAt(task.getCompletedAt());
        response.setMessage(task.getMessage());
        response.setItemPage(page);
        response.setItemPageSize(pageSize);
        response.setItemTotal((int) itemMapper.countByTaskId(task.getId(), status, keyword));
        response.setItems(itemMapper.selectByTaskId(task.getId(), status, keyword, pageSize, offset)
                .stream().map(this::toItemResponse).toList());
        return response;
    }

    /**
     * 标的状态筛选：空表示不限；非法值直接报错，避免拼错状态时静默返回全部条目。
     */
    private String normalizeItemStatus(String rawStatus) {
        String status = rawStatus == null || rawStatus.isBlank()
                ? null : rawStatus.trim().toUpperCase(Locale.ROOT);
        if (status != null && !ITEM_STATUSES.contains(status)) {
            throw new BizException("标的状态仅支持 PENDING、RUNNING、SUCCESS、FAILED 或 CANCELLED");
        }
        return status;
    }

    private String normalizeKeyword(String rawKeyword) {
        return rawKeyword == null || rawKeyword.isBlank() ? null : rawKeyword.trim();
    }

    private HistorySyncTaskItemResponse toItemResponse(HistorySyncTaskItem item) {
        HistorySyncTaskItemResponse response = new HistorySyncTaskItemResponse();
        response.setId(item.getId());
        response.setInstrumentType(item.getInstrumentType());
        response.setFundType(item.getFundType());
        response.setCode(item.getCode());
        response.setName(item.getName());
        response.setStatus(item.getStatus());
        response.setMessage(item.getMessage());
        response.setPointCount(item.getPointCount());
        response.setStartedAt(item.getStartedAt());
        response.setFinishedAt(item.getFinishedAt());
        return response;
    }
}
