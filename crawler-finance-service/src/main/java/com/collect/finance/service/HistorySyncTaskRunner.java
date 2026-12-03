package com.collect.finance.service;

import com.collect.finance.dto.FullHistorySyncResult;
import com.collect.finance.entity.HistorySyncTask;
import com.collect.finance.entity.HistorySyncTaskItem;
import com.collect.finance.mapper.HistorySyncTaskItemMapper;
import com.collect.finance.mapper.HistorySyncTaskMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class HistorySyncTaskRunner {

    private final HistorySyncTaskMapper taskMapper;
    private final HistorySyncTaskItemMapper itemMapper;
    private final FundManagementService fundManagementService;
    private final StockInvestmentBacktestService stockInvestmentBacktestService;
    private final FundCatalogService fundCatalogService;
    private final StockCatalogService stockCatalogService;
    /**
     * 正在执行的任务 → 工作线程，用于取消时立即中断进行中的同步请求。
     */
    private final Map<Long, Thread> runningWorkers = new ConcurrentHashMap<>();

    public HistorySyncTaskRunner(HistorySyncTaskMapper taskMapper,
                                 HistorySyncTaskItemMapper itemMapper,
                                 FundManagementService fundManagementService,
                                 StockInvestmentBacktestService stockInvestmentBacktestService,
                                 FundCatalogService fundCatalogService,
                                 StockCatalogService stockCatalogService) {
        this.taskMapper = taskMapper;
        this.itemMapper = itemMapper;
        this.fundManagementService = fundManagementService;
        this.stockInvestmentBacktestService = stockInvestmentBacktestService;
        this.fundCatalogService = fundCatalogService;
        this.stockCatalogService = stockCatalogService;
    }

    /**
     * 取消请求落库后立即中断该任务的工作线程：进行中的 HTTP 请求、限速等待
     * 和分段同步循环都会在下一个中断检查点马上停止，实现“立即取消”。
     */
    public void requestCancellation(long taskId) {
        Thread worker = runningWorkers.get(taskId);
        if (worker != null) {
            worker.interrupt();
        }
    }

    /**
     * 该任务当前是否还有工作线程在跑。线程已消失（异常退出、从未被提交）的活动任务
     * 属于卡死状态，可以被强制继续接管。
     */
    public boolean hasLiveWorker(long taskId) {
        Thread worker = runningWorkers.get(taskId);
        return worker != null && worker.isAlive();
    }

    @Async("historySyncExecutor")
    public void executeAsync(long taskId) {
        if (taskMapper.start(taskId) != 1) {
            return;
        }
        runningWorkers.put(taskId, Thread.currentThread());
        try {
            executeTask(taskId);
        } finally {
            runningWorkers.remove(taskId);
            // 清理中断标志，避免污染线程池中的后续任务
            Thread.interrupted();
        }
    }

    private void executeTask(long taskId) {
        HistorySyncTask task = taskMapper.selectById(taskId);
        long lastItemId = 0;
        List<HistorySyncTaskItem> items;
        do {
            items = itemMapper.selectNextPendingBatch(taskId, lastItemId, 100);
            for (HistorySyncTaskItem item : items) {
                lastItemId = item.getId();
                if (Thread.currentThread().isInterrupted()) {
                    itemMapper.cancelRunningItems(taskId);
                    finishCancellation(taskId);
                    return;
                }
                if (itemMapper.claimForProcessing(taskId, item.getId()) != 1) {
                    finishCancellation(taskId);
                    return;
                }
                try {
                    String message;
                    if ("FUND".equals(task.getInstrumentType())) {
                        syncProfileQuietly(item.getFundType(), item.getCode());
                        FullHistorySyncResult result = fundManagementService.syncAllHistory(
                                item.getFundType(), item.getCode());
                        item.setPointCount(result.pointCount());
                        message = result.message();
                        if (!result.successful()) {
                            item.setStatus("FAILED");
                            item.setMessage(limitMessage(message));
                            item.setFinishedAt(LocalDateTime.now());
                            itemMapper.updateById(item);
                            taskMapper.recordItemCompletion(taskId, 0, 1);
                            continue;
                        }
                    } else {
                        syncStockProfileQuietly(item.getCode());
                        FullHistorySyncResult result = stockInvestmentBacktestService.syncAllHistory(item.getCode());
                        item.setPointCount(result.pointCount());
                        message = result.message();
                    }
                    item.setStatus("SUCCESS");
                    item.setMessage(limitMessage(message));
                    item.setFinishedAt(LocalDateTime.now());
                    itemMapper.updateById(item);
                    taskMapper.recordItemCompletion(taskId, 1, 0);
                } catch (SyncTaskCancelledException exception) {
                    cancelCurrentItem(taskId, item, exception.getMessage());
                    return;
                } catch (RuntimeException exception) {
                    if (Thread.currentThread().isInterrupted()) {
                        cancelCurrentItem(taskId, item, "用户取消了同步任务");
                        return;
                    }
                    String message = exception.getMessage() == null ? "同步失败" : exception.getMessage();
                    item.setStatus("FAILED");
                    item.setMessage(message.length() > 2000 ? message.substring(0, 2000) : message);
                    item.setFinishedAt(LocalDateTime.now());
                    itemMapper.updateById(item);
                    taskMapper.recordItemCompletion(taskId, 0, 1);
                    log.error("Failed to synchronize complete history: taskId={}, type={}, code={}",
                            taskId, task.getInstrumentType(), item.getCode(), exception);
                }
            }
        } while (!items.isEmpty());
        finishCancellation(taskId);
    }

    private void finishCancellation(long taskId) {
        itemMapper.cancelPendingItems(taskId);
        taskMapper.finishCancellation(taskId);
    }

    /**
     * 取消发生时正在同步的条目记为 CANCELLED，随后结束整个任务。
     */
    private void cancelCurrentItem(long taskId, HistorySyncTaskItem item, String message) {
        // 清除中断标志，保证取消后的数据库写入不被中断
        Thread.interrupted();
        item.setStatus("CANCELLED");
        item.setMessage(limitMessage(message == null ? "用户取消了同步任务" : message));
        item.setFinishedAt(LocalDateTime.now());
        itemMapper.updateById(item);
        finishCancellation(taskId);
    }

    /**
     * 历史行情同步前先同步基金档案（含成立日期），档案失败不影响行情同步本身。
     */
    private void syncProfileQuietly(String fundType, String code) {
        try {
            fundCatalogService.syncProfile(fundType, code);
        } catch (SyncTaskCancelledException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.warn("Failed to sync fund profile before history sync: fundType={}, code={}",
                    fundType, code, exception);
        }
    }

    /**
     * 历史行情同步前先同步股票档案（含成立日期），档案失败不影响行情同步本身。
     */
    private void syncStockProfileQuietly(String code) {
        try {
            stockCatalogService.syncProfile(code);
        } catch (SyncTaskCancelledException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.warn("Failed to sync stock profile before history sync: code={}", code, exception);
        }
    }

    private String limitMessage(String message) {
        return message.length() > 2000 ? message.substring(0, 2000) : message;
    }
}
