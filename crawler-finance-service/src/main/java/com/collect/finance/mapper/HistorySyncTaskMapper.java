package com.collect.finance.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.collect.finance.entity.HistorySyncTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface HistorySyncTaskMapper extends BaseMapper<HistorySyncTask> {

    @Update("""
            UPDATE history_sync_task
            SET status = 'RUNNING', started_at = CURRENT_TIMESTAMP
            WHERE id = #{taskId} AND status = 'PENDING'
            """)
    int start(@Param("taskId") long taskId);

    @Update("""
            UPDATE history_sync_task
            SET completed_at = IF(status = 'RUNNING' AND finished_count + 1 >= total_count,
                                  CURRENT_TIMESTAMP, completed_at),
                finished_count = finished_count + 1,
                success_count = success_count + #{successIncrement},
                failed_count = failed_count + #{failedIncrement},
                status = IF(status = 'RUNNING' AND finished_count >= total_count, 'COMPLETED', status)
            WHERE id = #{taskId} AND status IN ('RUNNING', 'CANCELLING')
            """)
    int recordItemCompletion(@Param("taskId") long taskId,
                             @Param("successIncrement") int successIncrement,
                             @Param("failedIncrement") int failedIncrement);

    @Update("""
            UPDATE history_sync_task
            SET status = 'CANCELLED',
                finished_count = total_count,
                message = '用户取消了同步任务',
                completed_at = CURRENT_TIMESTAMP
            WHERE id = #{taskId} AND status = 'PENDING'
            """)
    int cancelPending(@Param("taskId") long taskId);

    @Update("""
            UPDATE history_sync_task
            SET status = 'CANCELLING', message = '正在停止同步任务'
            WHERE id = #{taskId} AND status = 'RUNNING'
            """)
    int requestCancellation(@Param("taskId") long taskId);

    @Update("""
            UPDATE history_sync_task
            SET status = 'CANCELLED',
                finished_count = total_count,
                message = '用户取消了同步任务',
                completed_at = CURRENT_TIMESTAMP
            WHERE id = #{taskId} AND status = 'CANCELLING'
            """)
    int finishCancellation(@Param("taskId") long taskId);

    /**
     * 继续（只补未同步的标的）：把已结束的任务重新排队，标的由
     * {@link HistorySyncTaskItemMapper#resetUnstartedItems} 逐条恢复。
     * 已失败的标的保持失败不重跑，因此 finished/failed 计数保留失败部分，
     * 否则任务永远凑不满 total 也就不会回到已完成。
     * EXISTS 条件保证没有待同步标的的任务不会被重新启动。
     */
    @Update("""
            UPDATE history_sync_task
            SET status = 'PENDING',
                started_at = NULL,
                completed_at = NULL,
                message = NULL,
                finished_count = (
                    SELECT COUNT(*) FROM history_sync_task_item
                    WHERE task_id = #{taskId} AND status IN ('SUCCESS', 'FAILED')
                ),
                success_count = (
                    SELECT COUNT(*) FROM history_sync_task_item
                    WHERE task_id = #{taskId} AND status = 'SUCCESS'
                ),
                failed_count = (
                    SELECT COUNT(*) FROM history_sync_task_item
                    WHERE task_id = #{taskId} AND status = 'FAILED'
                )
            WHERE id = #{taskId}
              AND status IN ('COMPLETED', 'FAILED', 'CANCELLED')
              AND EXISTS (
                  SELECT 1 FROM history_sync_task_item
                  WHERE task_id = #{taskId} AND status IN ('PENDING', 'CANCELLED', 'RUNNING')
              )
            """)
    int requestResume(@Param("taskId") long taskId);

    /**
     * 重试（除已成功外全部重新开始）：标的由
     * {@link HistorySyncTaskItemMapper#resetUnsuccessfulItems} 逐条恢复，
     * 因此失败计数清零、已完成只保留成功部分。
     */
    @Update("""
            UPDATE history_sync_task
            SET status = 'PENDING',
                started_at = NULL,
                completed_at = NULL,
                message = NULL,
                finished_count = (
                    SELECT COUNT(*) FROM history_sync_task_item
                    WHERE task_id = #{taskId} AND status = 'SUCCESS'
                ),
                success_count = (
                    SELECT COUNT(*) FROM history_sync_task_item
                    WHERE task_id = #{taskId} AND status = 'SUCCESS'
                ),
                failed_count = 0
            WHERE id = #{taskId}
              AND status IN ('COMPLETED', 'FAILED', 'CANCELLED')
              AND EXISTS (
                  SELECT 1 FROM history_sync_task_item
                  WHERE task_id = #{taskId} AND status <> 'SUCCESS'
              )
            """)
    int requestRetry(@Param("taskId") long taskId);

    /**
     * 把卡死的活动任务（等待中/同步中/正在取消但没有工作线程在跑）先落为失败，
     * 再由继续同步的常规流程重新排队，保证每一步的状态都可被恢复。
     */
    @Update("""
            UPDATE history_sync_task
            SET status = 'FAILED',
                message = '任务已中断，正在强制继续',
                completed_at = CURRENT_TIMESTAMP
            WHERE id = #{taskId} AND status IN ('PENDING', 'RUNNING', 'CANCELLING')
            """)
    int markStuckTaskInterrupted(@Param("taskId") long taskId);
}
