package com.collect.finance.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.collect.finance.dto.HistorySyncBatchRequest;
import com.collect.finance.entity.HistorySyncTaskItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface HistorySyncTaskItemMapper extends BaseMapper<HistorySyncTaskItem> {

    @Insert("""
            INSERT INTO history_sync_task_item
                (task_id, instrument_type, fund_type, code, name, status)
            SELECT #{taskId}, 'FUND', fund_type, code, name, 'PENDING'
            FROM fund_catalog
            """)
    int insertFundItems(@Param("taskId") long taskId);

    @Insert("""
            INSERT INTO history_sync_task_item
                (task_id, instrument_type, code, name, status)
            SELECT #{taskId}, 'STOCK', code, name, 'PENDING'
            FROM stock_catalog
            """)
    int insertStockItems(@Param("taskId") long taskId);

    /**
     * 单个基金的完整历史行情同步：只把这一只基金写入任务标的，基金不在目录里时插入 0 行。
     */
    @Insert("""
            INSERT INTO history_sync_task_item
                (task_id, instrument_type, fund_type, code, name, status)
            SELECT #{taskId}, 'FUND', fund_type, code, name, 'PENDING'
            FROM fund_catalog
            WHERE fund_type = #{fundType} AND code = #{code}
            """)
    int insertSingleFundItem(@Param("taskId") long taskId, @Param("fundType") String fundType,
                             @Param("code") String code);

    /**
     * 批量同步：只把目录中真实存在的标的写入任务，请求里不在目录中的标的自然跳过；
     * 请求中的重复代码也只会写入一次（同一目录行最多匹配一行）。
     */
    @Insert("""
            <script>
            INSERT INTO history_sync_task_item
                (task_id, instrument_type, fund_type, code, name, status)
            SELECT #{taskId}, 'FUND', f.fund_type, f.code, f.name, 'PENDING'
            FROM fund_catalog f
            WHERE (f.fund_type, f.code) IN
            <foreach collection="items" item="item" open="(" separator="," close=")">
                (#{item.fundType}, #{item.code})
            </foreach>
            </script>
            """)
    int insertBatchFundItems(@Param("taskId") long taskId,
                             @Param("items") List<HistorySyncBatchRequest.Item> items);

    @Insert("""
            <script>
            INSERT INTO history_sync_task_item
                (task_id, instrument_type, code, name, status)
            SELECT #{taskId}, 'STOCK', s.code, s.name, 'PENDING'
            FROM stock_catalog s
            WHERE s.code IN
            <foreach collection="items" item="item" open="(" separator="," close=")">
                #{item.code}
            </foreach>
            </script>
            """)
    int insertBatchStockItems(@Param("taskId") long taskId,
                              @Param("items") List<HistorySyncBatchRequest.Item> items);

    /** 批量写入前先统计目录里能匹配到的标的，全部匹配不到时不落空任务 */
    @Select("""
            <script>
            SELECT COUNT(*) FROM fund_catalog f
            WHERE (f.fund_type, f.code) IN
            <foreach collection="items" item="item" open="(" separator="," close=")">
                (#{item.fundType}, #{item.code})
            </foreach>
            </script>
            """)
    long countBatchFundItems(@Param("items") List<HistorySyncBatchRequest.Item> items);

    @Select("""
            <script>
            SELECT COUNT(*) FROM stock_catalog s
            WHERE s.code IN
            <foreach collection="items" item="item" open="(" separator="," close=")">
                #{item.code}
            </foreach>
            </script>
            """)
    long countBatchStockItems(@Param("items") List<HistorySyncBatchRequest.Item> items);

    @Select("""
            <script>
            SELECT * FROM history_sync_task_item
            WHERE task_id = #{taskId}
            <if test="status != null and status != ''">
                AND status = #{status}
            </if>
            <if test="keyword != null and keyword != ''">
                AND (code LIKE CONCAT('%', #{keyword}, '%')
                     OR name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            ORDER BY CASE status
                WHEN 'RUNNING' THEN 0
                WHEN 'FAILED' THEN 1
                WHEN 'SUCCESS' THEN 2
                ELSE 3
            END, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<HistorySyncTaskItem> selectByTaskId(@Param("taskId") long taskId,
                                             @Param("status") String status,
                                             @Param("keyword") String keyword,
                                             @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            SELECT * FROM history_sync_task_item
            WHERE task_id = #{taskId}
              AND id > #{afterId}
              AND status = 'PENDING'
            ORDER BY id
            LIMIT #{limit}
            """)
    List<HistorySyncTaskItem> selectNextPendingBatch(@Param("taskId") long taskId,
                                                     @Param("afterId") long afterId,
                                                     @Param("limit") int limit);

    @Update("""
            UPDATE history_sync_task_item
            SET status = 'RUNNING', started_at = CURRENT_TIMESTAMP
            WHERE id = #{itemId}
              AND task_id = #{taskId}
              AND status = 'PENDING'
              AND EXISTS (
                  SELECT 1 FROM history_sync_task
                  WHERE id = #{taskId} AND status = 'RUNNING'
              )
            """)
    int claimForProcessing(@Param("taskId") long taskId, @Param("itemId") long itemId);

    @Update("""
            UPDATE history_sync_task_item
            SET status = 'CANCELLED',
                message = '任务已取消，未开始同步',
                finished_at = CURRENT_TIMESTAMP
            WHERE task_id = #{taskId} AND status = 'PENDING'
            """)
    int cancelPendingItems(@Param("taskId") long taskId);

    @Update("""
            UPDATE history_sync_task_item
            SET status = 'CANCELLED',
                message = '服务重启时取消任务',
                finished_at = CURRENT_TIMESTAMP
            WHERE task_id = #{taskId} AND status = 'RUNNING'
            """)
    int cancelRunningItems(@Param("taskId") long taskId);

    /**
     * 继续同步：只把尚未同步过的标的恢复为待处理（等待中、已取消，以及中断残留的
     * 同步中标的），已失败的标的保持失败不重跑。
     * EXISTS 条件限定只处理已结束的任务，此时残留的同步中标的一定是上一轮中断留下的。
     */
    @Update("""
            UPDATE history_sync_task_item
            SET status = 'PENDING',
                message = NULL,
                point_count = NULL,
                started_at = NULL,
                finished_at = NULL
            WHERE task_id = #{taskId}
              AND status IN ('PENDING', 'CANCELLED', 'RUNNING')
              AND EXISTS (
                  SELECT 1 FROM history_sync_task
                  WHERE id = #{taskId} AND status IN ('COMPLETED', 'FAILED', 'CANCELLED')
              )
            """)
    int resetUnstartedItems(@Param("taskId") long taskId);

    /**
     * 重试：除已成功外的标的全部重新开始（等待中、已取消、中断残留以及已失败的），
     * 并清空上一轮的结果字段与数据点数，已成功的标的保持不变。
     */
    @Update("""
            UPDATE history_sync_task_item
            SET status = 'PENDING',
                message = NULL,
                point_count = NULL,
                started_at = NULL,
                finished_at = NULL
            WHERE task_id = #{taskId}
              AND status <> 'SUCCESS'
              AND EXISTS (
                  SELECT 1 FROM history_sync_task
                  WHERE id = #{taskId} AND status IN ('COMPLETED', 'FAILED', 'CANCELLED')
              )
            """)
    int resetUnsuccessfulItems(@Param("taskId") long taskId);

    @Select("""
            <script>
            SELECT COUNT(*) FROM history_sync_task_item
            WHERE task_id = #{taskId}
            <if test="status != null and status != ''">
                AND status = #{status}
            </if>
            <if test="keyword != null and keyword != ''">
                AND (code LIKE CONCAT('%', #{keyword}, '%')
                     OR name LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            </script>
            """)
    long countByTaskId(@Param("taskId") long taskId,
                       @Param("status") String status, @Param("keyword") String keyword);

    @Select("""
            SELECT COUNT(*) FROM history_sync_task_item
            WHERE task_id = #{taskId} AND status = 'CANCELLED'
            """)
    int countCancelledByTaskId(@Param("taskId") long taskId);
}
