package com.company.ability.service.impl;

import com.company.ability.context.DimensionContext;
import com.company.ability.dto.PaTaskDTO;
import com.company.ability.dto.PaTaskOpDTO;
import com.company.ability.entity.AssessDimensionAuth;
import com.company.ability.entity.AssessTaskRater;
import com.company.ability.entity.AssessTaskRaterItem;
import com.company.ability.entity.PaItem;
import com.company.ability.entity.PaPost;
import com.company.ability.exception.BusinessException;
import com.company.ability.mapper.AssessTaskRaterItemMapper;
import com.company.ability.mapper.AssessTaskRaterMapper;
import com.company.ability.mapper.PaItemMapper;
import com.company.ability.mapper.PaPostMapper;
import com.company.ability.security.LoginUser;
import com.company.ability.security.UserContext;
import com.company.ability.service.AssessPushService;
import com.company.ability.service.PaScoreService;
import com.company.ability.service.PaTaskOpService;
import com.company.ability.service.PaTaskService;
import com.company.ability.service.RaterEligibilityService;
import com.company.ability.vo.PaTaskVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.Base64;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 测评任务运营实现（方案 17 §7.2）。
 *
 * <p>与旧 {@code AssessTaskOpService} 的差别：撤回不再走 {@code usp_assess_void} 存储过程，
 * 而是在这里显式做三件事 —— 删评级、重置页面、作废评价人。过程里那些
 * 「外部导入评级 / 流程钩子评级 / 年度分」的特例随旧表一起在 P3 删除，新模型只有一处评级来源。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaTaskOpServiceImpl implements PaTaskOpService {

    static final int ERR_TASK_NOT_FOUND = 40201;
    static final int ERR_PERIOD_CLOSED = 40203;
    static final int ERR_NEED_FORCE = 40206;
    static final int ERR_FORBIDDEN = 40207;
    static final int ERR_STATE_INVALID = 40208;
    /** 页面已封存（sql/64）：撤回 / 重算会改写分数，与快照分叉，必须先解除封存 */
    static final int ERR_SHEET_SEALED = 40209;

    /** uf_assess_task.status */
    private static final int TASK_RUNNING = 0;
    private static final int TASK_DONE = 2;
    /** 已取消：2026-11-14 起取消功能已移除，此状态不再产生，仅用于兼容存量数据 */
    private static final int TASK_CANCELLED = 3;
    private static final int TASK_VOIDED = 4;

    /** uf_assess_task_rater.status */
    private static final int RATER_PENDING = 0;
    private static final int RATER_SUBMITTED = 1;
    private static final int RATER_VOIDED = 3;

    /** uf_pa_sheet.status（无评价） */
    private static final int SHEET_INIT = 0;
    /** uf_pa_sheet.status（评价中 / 部分提交，PaScoreServiceImpl.SHEET_PARTIAL 同值） */
    private static final int SHEET_PARTIAL_SCORE = 1;

    private static final Map<Integer, String> STATUS_NAMES = Map.of(
            TASK_RUNNING, "进行中", TASK_DONE, "已完成",
            TASK_CANCELLED, "已取消", TASK_VOIDED, "已撤回");

    private static final Map<String, String> RATER_TYPE_NAMES = Map.of(
            "SELF", "自评", "LEADER", "直接上级", "RATER360", "360 测评人");

    private final JdbcTemplate jdbc;
    private final AssessPushService pushService;
    private final PaScoreService scoreService;
    private final ObjectMapper objectMapper;
    /** 补加 360 测评人：建行 + 落按项指派行，与发起侧同一套实体写入 */
    private final AssessTaskRaterMapper raterMapper;
    private final AssessTaskRaterItemMapper raterItemMapper;
    /** 补加 360 测评人前的可登录性校验，与发起侧同一套标准 */
    private final RaterEligibilityService eligibility;
    /** 重新发起要复用发起侧的全部校验（重复发起 / 人员可登录性 / 部门一致性），不另写一份 */
    private final PaTaskService taskService;
    /** 岗位是否还可用（重新发起预填时要判断原岗位有没有被停用） */
    private final PaPostMapper postMapper;
    private final PaItemMapper itemMapper;

    // ================================================================ 撤回

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaTaskVO.VoidResult voidTask(Long taskId, PaTaskOpDTO.VoidRequest req) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        requireNotSealed(head.sheetId);

        PaTaskVO.VoidResult result = new PaTaskVO.VoidResult();
        result.setTaskId(taskId);
        result.setSheetId(head.sheetId);

        // 幂等：已撤回的直接返回，不重复删评级
        if (head.status == TASK_VOIDED) {
            result.setAlreadyVoided(true);
            result.setFullRollback(false);
            result.setNoticeWritten(false);
            result.setNotifiedRaterCount(0);
            result.setNoticeError("任务此前已撤回，本次未执行任何操作");
            result.setSheetAfter(sheetAfter(head.sheetId));
            return result;
        }
        if (head.status == TASK_CANCELLED) {
            throw new BusinessException(ERR_STATE_INVALID, "该任务已取消，无需撤回，可直接删除");
        }
        if (head.status == TASK_DONE && !Boolean.TRUE.equals(req.getForce())) {
            throw new BusinessException(ERR_NEED_FORCE, "该任务已完成并已算出分数，确认撤回请传 force=true");
        }
        // 年度关闭后数据已冻结，不允许撤回
        Integer periodStatus = jdbc.queryForObject(
                "SELECT status FROM uf_assess_period WHERE id = ?", Integer.class, head.periodId);
        if (periodStatus != null && periodStatus == 1) {
            throw new BusinessException(ERR_PERIOD_CLOSED, "年度已关闭，请先重新开启年度再撤回");
        }

        // ① 删评级：该页上所有评价人的评级都不再有效（撤回 = 回到评价初）
        int ratings = jdbc.update("DELETE FROM uf_pa_rating WHERE sheet_id = ?", head.sheetId);
        // ② 页面行得分清空、页面回到「无评价」
        int comments = jdbc.update(
                "UPDATE uf_pa_sheet_item SET leader_score = NULL, rater360_score = NULL, self_score = NULL, " +
                "item_score = NULL, item_level_name = NULL, rater360_count = 0 WHERE sheet_id = ?", head.sheetId)
                + jdbc.update("UPDATE uf_pa_sheet SET status = ?, leader_score = NULL, rater360_score = NULL, " +
                        "self_score = NULL, total_score = NULL, band_name = NULL, comment_text = NULL, " +
                        "snapshot_json = NULL, update_time = SYSDATETIME() WHERE id = ?", SHEET_INIT, head.sheetId);
        // ③ 评价人作废（token 随之失效）
        int raters = jdbc.update("UPDATE uf_assess_task_rater SET status = ? WHERE task_id = ? AND status <> ?",
                RATER_VOIDED, taskId, RATER_VOIDED);

        int submitted = submittedCount(taskId);
        // ④ 任务置已撤回
        jdbc.update("UPDATE uf_assess_task SET status = ?, void_by = ?, void_time = SYSDATETIME(), " +
                        "void_reason = ?, update_time = SYSDATETIME() WHERE id = ?",
                TASK_VOIDED, currentOperatorId(), req.getReason(), taskId);

        result.setFullRollback(true);
        result.setVoidedRatingCount(ratings);
        result.setVoidedRaterCount(raters);
        result.setVoidedCommentCount(comments);
        result.setSubmittedRaterCount(submitted);
        result.setAlreadyVoided(false);
        result.setSheetAfter(sheetAfter(head.sheetId));

        writeVoidNotices(taskId, req.getReason(), result);
        log.info("撤回任务 taskId={}, sheetId={}, 删评级 {} 条, 作废评价人 {} 位, 通知 {} 人",
                taskId, head.sheetId, ratings, raters, result.getNotifiedRaterCount());
        return result;
    }

    // ================================================================ 单人作废重评

    /**
     * 单人作废重评（2026-12-05）：任务级撤回的对粒度补充。
     *
     * <p>任务级撤回是把整份评价推倒重来（删全部评级、作废全部链接）—— 名单选错才用得起。
     * 这里处理的是另一种场景：某个测评人评得不对（选错档位、评语不当），只需要他一个人
     * 重评，其他已提交的评价是有价值的，不应该被陪葬。</p>
     *
     * <p><b>口径（用户 2026-12-05 拍板）</b>：</p>
     * <ul>
     *   <li>B 方案：已完成任务不立即重算（少一个人的分数没有意义），而是总分 / 等级 /
     *       评语快照作废、任务退回「进行中」、页面回「评价中」，等该人重新提交后
     *       由提交链路 {@code pendingCount()==0} 自动重算收口 —— 与全员齐备才出分的
     *       既有口径一致，不需要新写一条算分路径。</li>
     *   <li>报告已封存禁止操作：封存快照 = 定稿，绕过它改分数等于让「已封存」
     *       和库里真实数据分叉（与任务级撤回共用 {@link #requireNotSealed}）。</li>
     *   <li>范围是所有角色：自评 / 直接上级 / 360 一视同仁。自评不参与算分，
     *       作废它只是清展示数据，但「退回进行中」仍然执行 —— 否则自评重交时
     *       任务已是已完成状态，会被 {@code assertSubmittable} 拦住，重评根本提交不了。</li>
     *   <li>链接重新生成：旧 token 立即失效（防止被作废的人继续用旧链接提交），
     *       新 token 随通知推给本人。</li>
     * </ul>
     *
     * <p><b>为什么其他已提交评级留在库里</b>：doRecalculate 按「库里现有评级」算平均，
     * 留着它们等该人重交后一起参与重算，正是「只影响这一个人」的语义；
     * 若把它们也删了，就和任务级撤回没有区别。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaTaskVO.RaterVoidResult voidRater(Long taskId, Long raterId, PaTaskOpDTO.RaterVoidRequest req) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        requireNotSealed(head.sheetId);
        if (head.status != TASK_RUNNING && head.status != TASK_DONE) {
            throw new BusinessException(ERR_STATE_INVALID, "任务" + STATUS_NAMES.get(head.status) + "，无需作废单条评价");
        }
        // 年度关闭后数据已冻结，与任务级撤回同一道闸
        Integer periodStatus = jdbc.queryForObject(
                "SELECT status FROM uf_assess_period WHERE id = ?", Integer.class, head.periodId);
        if (periodStatus != null && periodStatus == 1) {
            throw new BusinessException(ERR_PERIOD_CLOSED, "年度已关闭，请先重新开启年度再操作");
        }

        Map<String, Object> rater = jdbc.queryForMap(
                "SELECT r.id, r.rater_resource_id, r.rater_type, r.status, h.lastname AS rater_name" +
                " FROM uf_assess_task_rater r LEFT JOIN HrmResource h ON h.id = r.rater_resource_id" +
                " WHERE r.id = ? AND r.task_id = ?", raterId, taskId);
        int raterStatus = intOf(rater.get("status"));
        if (raterStatus == RATER_PENDING) {
            throw new BusinessException(ERR_STATE_INVALID, "该评价人尚未提交，无需作废（可直接催办）");
        }
        if (raterStatus == RATER_VOIDED) {
            throw new BusinessException(ERR_STATE_INVALID, "该评价人此前已被作废，不能再作废");
        }

        PaTaskVO.RaterVoidResult result = new PaTaskVO.RaterVoidResult();
        result.setTaskId(taskId);
        result.setSheetId(head.sheetId);
        result.setRaterId(raterId);
        result.setRaterResourceId(num(rater.get("rater_resource_id")));
        result.setTaskStatusBefore(head.status);

        // ① 删该人的评级：只删他一个人的，其他人的评级是有效结果，留着参与重算
        int ratings = jdbc.update(
                "DELETE FROM uf_pa_rating WHERE sheet_id = ? AND rater_resource_id = ? AND rater_type = ?",
                head.sheetId, num(rater.get("rater_resource_id")), str(rater.get("rater_type")));
        result.setVoidedRatingCount(ratings);

        // ② 该行回到待评、清草稿与评语、换新 token（旧链接立即失效）
        jdbc.update("UPDATE uf_assess_task_rater SET status = ?, draft_json = NULL, draft_time = NULL," +
                        " draft_version = draft_version + 1, submit_time = NULL, comment = NULL," +
                        " access_token = ? WHERE id = ?",
                RATER_PENDING, newToken(), raterId);

        // ③ 页面结论作废 + 任务退回进行中（B 方案）。clearPartialSheet 同时处理「任务未完成
        //    但页面可能已有部分分数」的情况 —— 作废总是把页面打回重算，覆盖所有起始状态。
        jdbc.update("UPDATE uf_pa_sheet SET total_score = NULL, band_name = NULL, comment_text = NULL," +
                        " snapshot_json = NULL, status = ?, update_time = SYSDATETIME() WHERE id = ?",
                SHEET_PARTIAL_SCORE, head.sheetId);
        jdbc.update("UPDATE uf_pa_sheet_item SET leader_score = NULL, rater360_score = NULL," +
                        " self_score = NULL, item_score = NULL, item_level_name = NULL, rater360_count = 0" +
                        " WHERE sheet_id = ?", head.sheetId);
        jdbc.update("UPDATE uf_assess_task SET status = ?, update_time = SYSDATETIME() WHERE id = ?",
                TASK_RUNNING, taskId);

        result.setSheetAfter(sheetAfter(head.sheetId));

        // ④ 通知本人（新链接在 token 里，随消息推给他）。推送失败不回滚作废本身。
        writeRaterVoidNotice(taskId, taskId == 0 ? null : str(rater.get("rater_name")),
                (String) rater.get("rater_type"), num(rater.get("rater_resource_id")),
                req.getReason(), result);
        log.info("单人作废重评 taskId={}, raterId={}, 类型={}, 删评级 {} 条, 任务 {} -> 进行中",
                taskId, raterId, rater.get("rater_type"), ratings,
                head.status == TASK_DONE ? "已完成" : "进行中");
        return result;
    }

    /**
     * 单人作废通知：只发给被作废的人。新链接随消息带出 —— 旧链接已失效，
     * 不重新生成的话他连重评的入口都没有。
     */
    private void writeRaterVoidNotice(long taskId, String raterName, String raterType,
                                      long raterResourceId, String reason,
                                      PaTaskVO.RaterVoidResult result) {
        try {
            Map<String, Object> row = taskHeadRow(taskId);
            String token = jdbc.queryForObject(
                    "SELECT access_token FROM uf_assess_task_rater WHERE id = ?", String.class,
                    result.getRaterId());
            AssessPushService.PushOutcome outcome = pushService.writeRaterVoid(
                    raterResourceId, raterName, raterType, str(row.get("target_name")),
                    intOf(row.get("year")), reason, token);
            result.setNoticeWritten(true);
            result.setNotifiedRaterCount(outcome.written());
            result.setNoticeError(outcome.warningText());
        } catch (Exception e) {
            log.error("单人作废通知写入失败 taskId={}, raterId={}", taskId, result.getRaterId(), e);
            result.setNoticeWritten(false);
            result.setNotifiedRaterCount(0);
            result.setNoticeError("通知消息写入失败：" + e.getMessage() + "，请手工转达新链接");
        }
    }

    // ================================================================ 删除评价人

    /**
     * 删除评价人（2026-12-05）：当初选错了人，这个人根本不该出现在名单里。
     *
     * <p>与 {@link #voidRater}（作废重评）的差别是目的：重评是「评错了，让他重来」；
     * 删除是「这个人就不该评」。所以评价人行**物理删除**（连 360 按项指派行一起），
     * 进度分母随之少一人，剩下的人交齐就能出分 —— 不会被一个永远不交的幽灵待评人卡住。</p>
     *
     * <p><b>静默不发通知</b>（用户拍板）：选错的人本就不该收到任何测评消息，
     * 删除他等于纠正一个不该存在的指派，不是对他做了什么需要解释的事。</p>
     *
     * <p><b>已提交的也允许删</b>：他已交的评级一并清掉（那些分数不该留在报告里）。
     * 页面结论作废 + 任务退回进行中与重评同一逻辑 —— 剩余评价人交齐后自动重算收口。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaTaskVO.RaterDeleteResult deleteRater(Long taskId, Long raterId) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        requireNotSealed(head.sheetId);
        if (head.status != TASK_RUNNING && head.status != TASK_DONE) {
            throw new BusinessException(ERR_STATE_INVALID, "任务" + STATUS_NAMES.get(head.status) + "，无需删除评价人");
        }
        Integer periodStatus = jdbc.queryForObject(
                "SELECT status FROM uf_assess_period WHERE id = ?", Integer.class, head.periodId);
        if (periodStatus != null && periodStatus == 1) {
            throw new BusinessException(ERR_PERIOD_CLOSED, "年度已关闭，请先重新开启年度再操作");
        }

        Map<String, Object> rater = jdbc.queryForMap(
                "SELECT r.id, r.rater_resource_id, r.rater_type, r.status, r.access_token, h.lastname AS rater_name" +
                " FROM uf_assess_task_rater r LEFT JOIN HrmResource h ON h.id = r.rater_resource_id" +
                " WHERE r.id = ? AND r.task_id = ?", raterId, taskId);

        // 只对 360 开放（2026-12-05 用户拍板）：自评/直接上级是任务的结构骨架，
        // 发起时一人固定一条链接；中途删掉他们的唯一方式是撤回整单重发。
        // 半途删掉「上级」这类角色会让报告失去归属，也没有「重新加回来」的入口。
        if (!"RATER360".equals(str(rater.get("rater_type")))) {
            throw new BusinessException(ERR_FORBIDDEN,
                    RATER_TYPE_NAMES.getOrDefault(str(rater.get("rater_type")), "该角色")
                            + "是任务固定角色，不能删除；如需调整请撤回任务后重新发起");
        }

        PaTaskVO.RaterDeleteResult result = new PaTaskVO.RaterDeleteResult();
        result.setTaskId(taskId);
        result.setSheetId(head.sheetId);
        result.setRaterId(raterId);
        result.setRaterResourceId(num(rater.get("rater_resource_id")));
        result.setRaterName(str(rater.get("rater_name")));
        result.setTaskStatusBefore(head.status);

        // ① 已提交的先清评级：删行以后按 (sheet, rater_resource_id, rater_type) 还能定位，
        //    但趁行还在先删，日志里能对上「删了谁、清了几条」
        int ratings = 0;
        if (intOf(rater.get("status")) == RATER_SUBMITTED) {
            ratings = jdbc.update(
                    "DELETE FROM uf_pa_rating WHERE sheet_id = ? AND rater_resource_id = ? AND rater_type = ?",
                    head.sheetId, num(rater.get("rater_resource_id")), str(rater.get("rater_type")));
        }
        result.setDeletedRatingCount(ratings);

        // ② 按项指派行 + 评价人行一起物理删除（唯一索引按 task+type+resource 定位的行没了，
        //    旧 token 随行消失 —— 不存在「旧链接还活着」的问题）
        jdbc.update("DELETE FROM uf_assess_task_rater_item WHERE rater_id = ?", raterId);
        jdbc.update("DELETE FROM uf_assess_task_rater WHERE id = ?", raterId);

        // ③ 页面结论作废 + 任务退回进行中：与作废重评同一段（B 方案）。
        //    先打回「评价中」，再判断是否要立即收口 —— 删行不同于作废重评：
        //    被删的人不会再有「重新提交」这个事件，若他恰是最后一位非自评待评人，
        //    不会有人替这次删除触发 finish，任务会永远停在评价中。
        jdbc.update("UPDATE uf_pa_sheet SET total_score = NULL, band_name = NULL, comment_text = NULL," +
                        " snapshot_json = NULL, status = ?, update_time = SYSDATETIME() WHERE id = ?",
                SHEET_PARTIAL_SCORE, head.sheetId);
        jdbc.update("UPDATE uf_pa_sheet_item SET leader_score = NULL, rater360_score = NULL," +
                        " self_score = NULL, item_score = NULL, item_level_name = NULL, rater360_count = 0" +
                        " WHERE sheet_id = ?", head.sheetId);
        jdbc.update("UPDATE uf_assess_task SET status = ?, update_time = SYSDATETIME() WHERE id = ?",
                TASK_RUNNING, taskId);

        // ④ 分母已少一人：剩余非自评待评人为 0 就立即按现有评级重算收口
        //    （口径 #13 不含自评，与提交侧 pendingCount / 手工重算 retry 同一口径）
        Integer pending = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = ? AND status = ?" +
                        " AND rater_type <> 'SELF'",
                Integer.class, taskId, RATER_PENDING);
        if (pending != null && pending == 0) {
            scoreService.finish(taskId);
        }

        result.setSheetAfter(sheetAfter(head.sheetId));
        log.info("删除评价人 taskId={}, raterId={}, 类型={}, 清评级 {} 条, 任务 {} -> 进行中{}, 剩余待评 {}",
                taskId, raterId, rater.get("rater_type"), ratings,
                head.status == TASK_DONE ? "已完成" : "进行中",
                (pending != null && pending == 0) ? "(立即重算收口)" : "", pending);
        return result;
    }

    // ================================================================ 补加 360 测评人

    /**
     * 补加 360 测评人（2026-12-05）：发起时漏选了人，或中途发现某项还该有一个人评。
     *
     * <p>与发起时同一套「按项指派」：建 rater 行（新 token）→ 落指派行 → 更新
     * {@code client_count} 快照 → 发邀请消息。发起时是整批人一起入队（{@code writeInvites}），
     * 这里只有一条链接要发，单条入队 —— 但文案、引导语、按收件人维度分流与发起完全一致，
     * 不能出现「发起时收到的消息和补加时收到的长得不一样」。</p>
     *
     * <p><b>只对 360 开放</b>（用户拍板）：自评/直接上级一人固定一条，中途加会破坏
     * 「任务只有一个上级」的结构；360 本来就是 N 个，加人是自然的。</p>
     *
     * <p><b>已完成任务也允许加</b>：加的人是新的待评人，任务退回进行中、页面结论
     * 作废与删除/重评同一逻辑；他交完后由提交链路自动重算收口。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaTaskVO.RaterAddResult addRater(Long taskId, PaTaskOpDTO.RaterAddRequest req) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        requireNotSealed(head.sheetId);
        if (head.status != TASK_RUNNING && head.status != TASK_DONE) {
            throw new BusinessException(ERR_STATE_INVALID,
                    "任务" + STATUS_NAMES.get(head.status) + "，不能添加评价人");
        }
        Integer periodStatus = jdbc.queryForObject(
                "SELECT status FROM uf_assess_period WHERE id = ?", Integer.class, head.periodId);
        if (periodStatus != null && periodStatus == 1) {
            throw new BusinessException(ERR_PERIOD_CLOSED, "年度已关闭，请先重新开启年度再操作");
        }

        // ① 项校验：必须都属于该页面岗位的「启用 + 配了 360 主体」能力项，且至少 1 项
        //    （@NotEmpty 只挡 null/空列表；全 null 的元素在这里挡）
        long postId = jdbc.queryForObject(
                "SELECT post_id FROM uf_pa_sheet WHERE id = ?", Long.class, head.sheetId);
        Map<Long, PaItem> allowed = itemMapper.selectList(new LambdaQueryWrapper<PaItem>()
                        .eq(PaItem::getPostId, postId)
                        .eq(PaItem::getStatus, 1)
                        .eq(PaItem::getRater360, 1))
                .stream().collect(Collectors.toMap(PaItem::getId, i -> i));
        List<Long> itemIds = req.getItemIds() == null ? List.of()
                : req.getItemIds().stream().filter(Objects::nonNull).distinct().toList();
        if (itemIds.isEmpty()) {
            throw new BusinessException(ERR_STATE_INVALID, "请至少勾选 1 个能力项");
        }
        for (Long itemId : itemIds) {
            PaItem item = allowed.get(itemId);
            if (item == null) {
                throw new BusinessException(ERR_STATE_INVALID,
                        "能力项 " + itemId + " 不是该岗位可指派的 360 能力项，请重新勾选");
            }
        }

        // ② 人校验：不能是被测人本人、不能与现有评价人重复（UQ_tr 唯一索引兜底）、能登录
        long resourceId = req.getResourceId();
        Long targetId = jdbc.queryForObject(
                "SELECT resource_id FROM uf_assess_task WHERE id = ?", Long.class, taskId);
        if (targetId != null && targetId == resourceId) {
            throw new BusinessException(ERR_STATE_INVALID, "被测人本人不能作为 360 测评人（自评是独立的链接）");
        }
        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = ? AND rater_resource_id = ?",
                Integer.class, taskId, resourceId);
        if (dup != null && dup > 0) {
            throw new BusinessException(ERR_STATE_INVALID,
                    "「" + nameOf(resourceId) + "」已是本任务的评价人，不能重复添加");
        }
        RaterEligibilityService.Verdict problem = eligibility.problems(
                List.of(resourceId), Map.of(resourceId, "360 测评人")).stream().findFirst().orElse(null);
        if (problem != null) {
            throw new BusinessException(ERR_STATE_INVALID,
                    "「" + display(problem) + "」" + problem.message());
        }

        // ③ 建评价人行（新 token）+ 按项指派行。
        //    已完成的任务先作废页面结论、退回进行中 —— 新人是待评人，结论必然要重算；
        //    与删除/重评同一段（B 方案），他交完后由提交链路自动收口。
        if (head.status == TASK_DONE) {
            jdbc.update("UPDATE uf_pa_sheet SET total_score = NULL, band_name = NULL, comment_text = NULL," +
                            " snapshot_json = NULL, status = ?, update_time = SYSDATETIME() WHERE id = ?",
                    SHEET_PARTIAL_SCORE, head.sheetId);
            jdbc.update("UPDATE uf_pa_sheet_item SET leader_score = NULL, rater360_score = NULL," +
                            " self_score = NULL, item_score = NULL, item_level_name = NULL, rater360_count = 0" +
                            " WHERE sheet_id = ?", head.sheetId);
        }
        AssessTaskRater rater = new AssessTaskRater();
        rater.setTaskId(taskId);
        rater.setRaterType("RATER360");
        rater.setRaterResourceId(resourceId);
        rater.setStatus(RATER_PENDING);
        rater.setDraftVersion(0);
        rater.setRemindCount(0);
        rater.setAccessToken(newToken());
        raterMapper.insert(rater);
        for (Long itemId : itemIds) {
            AssessTaskRaterItem ri = new AssessTaskRaterItem();
            ri.setTaskId(taskId);
            ri.setRaterId(rater.getId());
            ri.setItemId(itemId);
            raterItemMapper.insert(ri);
        }
        // 360 人数快照跟着动：列表页「360 测评人 N 人」读的就是这一列
        jdbc.update("UPDATE uf_assess_task SET client_count = client_count + 1, status = ?," +
                " update_time = SYSDATETIME() WHERE id = ?", TASK_RUNNING, taskId);

        // ④ 邀请消息（文案与发起时同一套，项数说「他名下的几项」）
        Map<String, Object> row = taskHeadRow(taskId);
        String raterName = nameOf(resourceId);
        PaTaskVO.RaterAddResult result = new PaTaskVO.RaterAddResult();
        result.setTaskId(taskId);
        result.setSheetId(head.sheetId);
        result.setRaterId(rater.getId());
        result.setRaterResourceId(resourceId);
        result.setRaterName(raterName);
        result.setItemCount(itemIds.size());
        result.setPath("/pa/assess-fill/" + rater.getAccessToken());
        result.setAccessToken(rater.getAccessToken());
        try {
            AssessPushService.PushOutcome outcome = pushService.writeRaterInvite(resourceId, raterName,
                    str(row.get("target_name")), intOf(row.get("year")), itemIds.size(),
                    rater.getAccessToken());
            result.setNoticeWritten(true);
            result.setNotifiedRaterCount(outcome.written());
            result.setNoticeError(outcome.warningText());
        } catch (Exception e) {
            log.error("补加评价人邀请写入失败 taskId={}, raterId={}", taskId, rater.getId(), e);
            result.setNoticeWritten(false);
            result.setNotifiedRaterCount(0);
            result.setNoticeError("邀请消息写入失败：" + e.getMessage() + "，请手工转达评价链接");
        }
        log.info("补加 360 测评人 taskId={}, raterId={}, resourceId={}, 指派 {} 项, 邀请 {}",
                taskId, rater.getId(), resourceId, itemIds.size(),
                Boolean.TRUE.equals(result.getNoticeWritten()) ? "已写入" : "未写入");
        return result;
    }

    private String nameOf(long resourceId) {
        List<String> names = jdbc.queryForList(
                "SELECT lastname FROM HrmResource WHERE id = ?", String.class, resourceId);
        return names.isEmpty() ? "ID " + resourceId : names.get(0);
    }

    private static String display(RaterEligibilityService.Verdict v) {
        return v.name() == null || v.name().isBlank() ? "ID " + v.resourceId() : v.name();
    }

    @Override
    public PaTaskVO.VoidResult resendVoidNotice(Long taskId) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        if (head.status != TASK_VOIDED) {
            throw new BusinessException(ERR_STATE_INVALID, "只有已撤回的任务需要补发通知");
        }
        Map<String, Object> row = taskHeadRow(taskId);
        PaTaskVO.VoidResult result = new PaTaskVO.VoidResult();
        result.setTaskId(taskId);
        result.setSheetId(head.sheetId);
        writeVoidNotices(taskId, str(row.get("void_reason")), result);
        return result;
    }

    /**
     * 撤回通知：只发给已提交者（待评者本就未提交、无损失；重新发起时会收到新邀请）。
     * 撤回已提交，此后插消息失败不回滚撤回 —— 通知丢了可以补，数据错了不能补。
     */
    private void writeVoidNotices(Long taskId, String reason, PaTaskVO.VoidResult result) {
        try {
            Map<String, Object> row = taskHeadRow(taskId);
            List<Map<String, Object>> submitted = pushService.submittedRaters(taskId);
            if (submitted.isEmpty()) {
                result.setNoticeWritten(true);
                result.setNotifiedRaterCount(0);
                return;
            }
            AssessPushService.PushOutcome outcome = pushService.writeVoids(taskId,
                    str(row.get("target_name")), intOf(row.get("year")), reason, submitted);
            result.setNoticeWritten(true);
            result.setNotifiedRaterCount(outcome.written());
            // 算不出所属维度的人不会被推送（B 方案），必须回给操作人，否则「已通知 3 人」是假的
            result.setNoticeError(outcome.warningText());
            try {
                jdbc.update("UPDATE uf_assess_task SET void_notice_json = ? WHERE id = ?",
                        noticeSnapshot(str(row.get("target_name")), intOf(row.get("year")), reason,
                                outcome.written()), taskId);
            } catch (Exception e) {
                log.warn("留存通知快照失败 taskId={}: {}", taskId, e.getMessage());
            }
        } catch (Exception e) {
            log.error("撤回通知写入失败 taskId={}", taskId, e);
            result.setNoticeWritten(false);
            result.setNotifiedRaterCount(0);
            result.setNoticeError("通知消息写入失败：" + e.getMessage() + "，可在任务详情页补发");
        }
    }

    private String noticeSnapshot(String targetName, int year, String reason, int count) {
        Map<String, Object> m = new HashMap<>();
        m.put("targetName", targetName);
        m.put("year", year);
        m.put("reason", reason);
        m.put("notifiedCount", count);
        m.put("writtenAt", LocalDateTime.now().toString());
        try {
            return objectMapper.writeValueAsString(m);
        } catch (Exception e) {
            return null;
        }
    }

    // ================================================================ 催办

    @Override
    public PaTaskVO.RemindResult remind(Long taskId, PaTaskOpDTO.RemindRequest req) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        // 进行中 / 已完成都可催。已完成时唯一可能的待评人是自评（口径 #13：
        // 自评不阻断出分，收口后仍可补交，但补交前 HR 该能催）；
        // 非自评若还有待评的，任务不可能已完成。
        if (head.status != TASK_RUNNING && head.status != TASK_DONE) {
            throw new BusinessException(ERR_STATE_INVALID, "只有进行中或已完成的任务可以催办");
        }

        List<Long> only = req == null ? null : req.getRaterResourceIds();
        List<Map<String, Object>> pending = pushService.pendingRaters(taskId, only);

        PaTaskVO.RemindResult result = new PaTaskVO.RemindResult();
        result.setTaskId(taskId);
        result.setPendingRaterCount(pending.size());
        if (pending.isEmpty()) {
            result.setPushedCount(0);
            result.setRound(pushService.remindRound(taskId));
            result.setMessage("没有待评价的人，无需催办");
            return result;
        }

        int round = pushService.remindRound(taskId) + 1;
        Map<String, Object> row = taskHeadRow(taskId);
        AssessPushService.PushOutcome outcome = pushService.writeReminds(taskId, round,
                intOf(row.get("year")), str(row.get("target_name")), pending);
        int written = outcome.written();

        // 只累加真正被催到的人：指定催办时若按 status=0 全表更新，
        // 没被催的人 remind_count 也会涨，详情页的「已催 N 次」就失真了。
        // 2026-12-02 起还要再排掉「算不出所属维度、本次没推」的人 —— 他们没收到催办，
        // 计入轮次会让操作人以为已经催过一轮，下次不会再催。
        Set<Long> skippedIds = outcome.skipped().stream()
                .map(AssessPushService.Skipped::receiverId)
                .collect(Collectors.toSet());
        Long[] reminded = pending.stream()
                .map(r -> num(r.get("rater_resource_id")))
                .filter(id -> !skippedIds.contains(id))
                .toArray(Long[]::new);
        if (reminded.length > 0) {
            String in = String.join(",", java.util.Collections.nCopies(reminded.length, "?"));
            Object[] args = new Object[reminded.length + 1];
            args[0] = taskId;
            System.arraycopy(reminded, 0, args, 1, reminded.length);
            jdbc.update("UPDATE uf_assess_task_rater SET remind_count = remind_count + 1, "
                    + "last_remind_time = SYSDATETIME() WHERE task_id = ? AND rater_resource_id IN (" + in + ")",
                    args);
        }

        result.setRound(round);
        result.setPushedCount(written);
        String warning = outcome.warningText();
        // 已完成任务此时的待评人必然全是自评（口径 #13），文案点明这一点，
        // 否则操作人看到「已完成」任务还能催办会疑惑催的是谁。
        String audience = head.status == TASK_DONE
                ? "位未提交的自评人发送补交提醒"
                : "位未提交的评价人发送催办提醒";
        result.setMessage(warning == null
                ? "已向 " + written + " " + audience
                : "已向 " + written + " " + audience + "。" + warning);
        return result;
    }

    // ================================================================ 重算

    /**
     * 重新计算得分。
     *
     * <p>允许状态只有 {0, 2}：已撤回(4) 必须拒绝 —— 此时评价人全是 status=3，
     * 闸门会数出 pending=0 而放行，但评级已被删除，重算只会把页面写成空分数，
     * 搅乱「已撤回」语义。状态校验必须在闸门之前。</p>
     */
    @Override
    public PaTaskVO.RetryResult retry(Long taskId) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        requireNotSealed(head.sheetId);
        if (head.status == TASK_VOIDED || head.status == TASK_CANCELLED) {
            throw new BusinessException(ERR_STATE_INVALID,
                    "任务" + STATUS_NAMES.get(head.status) + "，不能重算");
        }

        // 不含自评（口径 #13）：自评不参与计算，没交自评不能卡住重算。
        // 这里必须与提交侧 pendingCount 用同一口径，否则会出现
        //「自动算分认为齐了、手工重算说没齐」的分裂。
        Integer pending = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = ? AND status = 0" +
                        " AND rater_type <> 'SELF'",
                Integer.class, taskId);
        if (pending != null && pending > 0) {
            throw new BusinessException(ERR_STATE_INVALID, "仍有 " + pending + " 位评价人未提交，不能重算");
        }

        PaTaskVO.RetryResult result = new PaTaskVO.RetryResult();
        result.setTaskId(taskId);
        result.setSheetId(head.sheetId);
        if (head.status == TASK_RUNNING) {
            // 全员齐备却仍是进行中（历史数据/手工改过状态）：这次重算同时收口
            result.setTaskStatus(TASK_DONE);
            result.setSheetStatus(scoreService.finish(taskId).getStatus());
        } else {
            result.setTaskStatus(head.status);
            result.setSheetStatus(scoreService.recalculate(head.sheetId).getStatus());
        }

        Map<String, Object> sheet = jdbc.queryForMap(
                "SELECT total_score, band_name FROM uf_pa_sheet WHERE id = ?", head.sheetId);
        result.setTotalScore(dec(sheet.get("total_score")));
        result.setBandName(str(sheet.get("band_name")));
        log.info("重算得分 taskId={}, sheetId={}, totalScore={}", taskId, head.sheetId, result.getTotalScore());
        return result;
    }

    // ================================================================ 删除

    /**
     * 删除已作废的任务记录。
     *
     * <p>删 {@code uf_assess_task} 与 {@code uf_assess_task_rater}；随后检查测评页：
     * 已没有任何其它任务引用时，把报告页（{@code uf_pa_sheet} 及明细、残留评级）一并删除，
     * 否则报告里会留下永远无人认领的孤儿页，还挡住岗位删除（引用保护）。
     * 页面被另一个任务（含已取消/已撤回）引用时保留 —— 「人+年」页面是共享的，
     * 不能把别人的测评一起搞坏。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaTaskVO.DeleteResult delete(Long taskId) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        if (head.status != TASK_CANCELLED && head.status != TASK_VOIDED) {
            throw new BusinessException(ERR_STATE_INVALID,
                    "只有已撤回的任务可以删除，当前状态：" + STATUS_NAMES.get(head.status));
        }

        // 指派关系跟着 rater 行走：rater 删了，指向它的行就是孤儿。
        // 生产上的外键没建级联（跨两套表结构，级联删除会让撤回路径不可控），所以在这里显式清。
        int assignRows = jdbc.update("DELETE FROM uf_assess_task_rater_item WHERE task_id = ?", taskId);
        int raters = jdbc.update("DELETE FROM uf_assess_task_rater WHERE task_id = ?", taskId);
        jdbc.update("DELETE FROM uf_assess_task WHERE id = ?", taskId);

        // 任务已删：此时没有任何任务引用本页，只剩其它任务可能引用 —— 直接按剩余引用判断。
        boolean sheetKept = false;
        {
            Integer others = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM uf_assess_task WHERE sheet_id = ?", Integer.class, head.sheetId);
            if (others != null && others > 0) {
                sheetKept = true;
            } else {
                // 残留评级先清（撤回已删过，这里是防御），再删明细与页面。
                jdbc.update("DELETE FROM uf_pa_rating WHERE sheet_id = ?", head.sheetId);
                jdbc.update("DELETE FROM uf_pa_sheet_item WHERE sheet_id = ?", head.sheetId);
                jdbc.update("DELETE FROM uf_pa_sheet WHERE id = ?", head.sheetId);
            }
        }
        log.info("删除任务 taskId={}, 状态={}, 删除评价人 {} 条、按项指派 {} 条, sheet {} {}",
                taskId, STATUS_NAMES.get(head.status), raters, assignRows, head.sheetId,
                sheetKept ? "被其它任务引用，保留" : "已级联删除");

        PaTaskVO.DeleteResult result = new PaTaskVO.DeleteResult();
        result.setTaskId(taskId);
        result.setDeletedRaterCount(raters);
        result.setSheetId(head.sheetId);
        result.setSheetKept(sheetKept);
        return result;
    }

    // ================================================================ 重新发起

    /**
     * 重新发起的预填数据（2026-11-25）。
     *
     * <p><b>为什么不复用 {@link #detail}</b>：详情是给「看进度」用的，它回的是评价人进度，
     * 没有「谁评哪几项」（在 uf_assess_task_rater_item 里），而且详情对已撤回任务返回的
     * 评价人全是「已作废」——直接拿它回填，页面会把作废名单当成有效名单。</p>
     *
     * <p><b>带不出来的一律进 warnings，不静默改</b>：岗位停用、年度关闭、能力项被删、
     * 人已经不在人员表 —— 这些都不该让「重新发起」变成一个悄悄丢数据的动作。
     * 页面把 warnings 原样列出来，缺的那一项留空由人补。</p>
     */
    @Override
    public PaTaskVO.RelaunchDraft relaunchDraft(Long taskId) {
        TaskHead head = loadTask(taskId);
        requireSameDimension(head);
        requireVoided(head);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT t.resource_id, t.replaced_by_task_id, p.year, p.status AS period_status," +
                "       s.post_id, s.post_name," +
                "       h.lastname AS target_name, h.departmentid AS current_dept_id" +
                " FROM uf_assess_task t" +
                " JOIN uf_assess_period p ON p.id = t.period_id" +
                " LEFT JOIN uf_pa_sheet s ON s.id = t.sheet_id" +
                " LEFT JOIN HrmResource h ON h.id = t.resource_id" +
                " WHERE t.id = ?", taskId);
        List<String> warnings = new ArrayList<>();

        PaTaskVO.RelaunchDraft draft = new PaTaskVO.RelaunchDraft();
        draft.setTaskId(taskId);
        draft.setSheetId(head.sheetId);
        draft.setResourceId(num(row.get("resource_id")));
        draft.setTargetName(str(row.get("target_name")));
        draft.setDepartmentId(row.get("current_dept_id") == null ? null : num(row.get("current_dept_id")));
        draft.setPostName(str(row.get("post_name")));
        draft.setReplacedByTaskId(row.get("replaced_by_task_id") == null
                ? null : num(row.get("replaced_by_task_id")));

        // 年度：关闭了的年度不能再往里发新任务（create 也会拒），所以不预选、只说明
        int year = intOf(row.get("year"));
        int periodStatus = intOf(row.get("period_status"));
        if (periodStatus == 0) {
            draft.setYear(year);
        } else {
            warnings.add("原任务的 " + year + " 年度已关闭，请重新选择年度");
        }

        // 岗位：停用/删除的岗位不能用于新任务，预填它只会让人以为能直接发起
        Long postId = row.get("post_id") == null ? null : num(row.get("post_id"));
        if (postId == null) {
            warnings.add("原任务没有关联岗位，请重新选择岗位");
        } else {
            PaPost post = postMapper.selectById(postId);
            if (post == null) {
                warnings.add("原任务的岗位「" + nullToDash(draft.getPostName()) + "」已被删除，请重新选择岗位");
                postId = null;
            } else if (post.getStatus() == null || post.getStatus() != 1) {
                warnings.add("原任务的岗位「" + post.getPostName() + "」已停用，请重新选择岗位");
                postId = null;
            } else {
                draft.setPostName(post.getPostName());
            }
        }
        draft.setPostId(postId);

        // 360 名单：一人一条 rater 行，撤回只改状态不删行，所以全量读得到
        List<Map<String, Object>> raterRows = jdbc.queryForList(
                "SELECT id, rater_resource_id FROM uf_assess_task_rater" +
                " WHERE task_id = ? AND rater_type = 'RATER360' ORDER BY id", taskId);
        Map<Long, Long> raterIdOf = new LinkedHashMap<>();  // resourceId -> raterId
        for (Map<String, Object> r : raterRows) {
            if (r.get("rater_resource_id") != null) {
                raterIdOf.put(num(r.get("rater_resource_id")), num(r.get("id")));
            }
        }
        Map<Long, List<Long>> peopleOfItem = new LinkedHashMap<>();
        Map<Long, Long> resourceOfRater = new HashMap<>();
        raterIdOf.forEach((resId, rid) -> resourceOfRater.put(rid, resId));
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT rater_id, item_id FROM uf_assess_task_rater_item WHERE task_id = ? ORDER BY id", taskId)) {
            Long resId = resourceOfRater.get(num(r.get("rater_id")));
            if (resId != null) {
                peopleOfItem.computeIfAbsent(num(r.get("item_id")), k -> new ArrayList<>()).add(resId);
            }
        }
        // 完全没有指派行 = 这张表上线（sql/60）之前发的任务：当时的口径是「这批人评全部 360 项」。
        // 注意不能拿「入参是旧的 rater360ResourceIds」来判断 —— 那条路径现在也会写指派行
        //（写的就是全部 360 项），从库里看与逐项选人完全一样，没有区分的必要。
        boolean legacy = peopleOfItem.isEmpty() && !raterIdOf.isEmpty();
        draft.setLegacyAllItems(legacy);

        // 人：姓名与组织信息按当前数据取（原任务只存了 ID，人改名/调岗后显示应该跟着变）
        Map<Long, PaTaskVO.RelaunchPerson> people = loadPeople(raterIdOf.keySet(), warnings);
        draft.setRater360People(new ArrayList<>(people.values()));
        // 被测人自己的姓名/部门也要带：页面要把它塞进人员下拉的候选里，否则标签显示成 ID
        draft.setTarget(loadPeople(List.of(draft.getResourceId()), new ArrayList<>())
                .get(draft.getResourceId()));
        if (draft.getDepartmentId() == null && draft.getTarget() != null) {
            draft.setDepartmentId(draft.getTarget().getDepartmentId());
        }

        // 按项：项的身份、名字、是否仍可指派都以当前岗位能力模型为准
        List<PaTaskVO.RelaunchRaterItem> items = new ArrayList<>();
        if (postId != null) {
            List<PaItem> postItems = itemMapper.selectList(new LambdaQueryWrapper<PaItem>()
                    .eq(PaItem::getPostId, postId)
                    .eq(PaItem::getStatus, 1)
                    .orderByAsc(PaItem::getCategoryId).orderByAsc(PaItem::getSort).orderByAsc(PaItem::getId));
            Map<Long, String> categoryNames = categoryNameOf(postItems);
            List<String> lostItems = new ArrayList<>();
            for (PaItem item : postItems) {
                if (!Objects.equals(item.getRater360(), 1)) {
                    // 这一项现在不给 360 评了：原任务指派过就说明，不指派就不用提
                    if (peopleOfItem.containsKey(item.getId())) {
                        lostItems.add(item.getItemName() + "（已改为只由上级评）");
                    }
                    continue;
                }
                PaTaskVO.RelaunchRaterItem ri = new PaTaskVO.RelaunchRaterItem();
                ri.setItemId(item.getId());
                ri.setItemName(item.getItemName());
                ri.setCategoryName(categoryNames.get(item.getCategoryId()));
                ri.setRaterText(item.getRaterText());
                ri.setUsable(true);
                // 旧口径：所有人评全部 360 项
                List<Long> assigned = legacy
                        ? new ArrayList<>(raterIdOf.keySet())
                        : peopleOfItem.getOrDefault(item.getId(), List.of());
                ri.setPeople(assigned.stream().map(people::get).filter(Objects::nonNull).toList());
                items.add(ri);
            }
            // 原任务指派过、但现在的岗位里已经没有这一项（项被删，或已停用不再进这个列表）
            if (!legacy) {
                List<Long> goneIds = peopleOfItem.keySet().stream()
                        .filter(id -> items.stream().noneMatch(i -> i.getItemId().equals(id)))
                        .toList();
                if (!goneIds.isEmpty()) {
                    // 名字从项表直接取：能力项停用后 selectList 查不到它，
                    // 但警告里说「能力项 #37」没法让人对照，必须给原名
                    Map<Long, String> goneNames = itemNamesOf(goneIds);
                    for (Long id : goneIds) {
                        lostItems.add(goneNames.getOrDefault(id, "能力项 #" + id));
                    }
                }
            }
            if (!lostItems.isEmpty()) {
                warnings.add("以下项已经不在岗位「" + nullToDash(draft.getPostName())
                        + "」的 360 评价范围里，未带出：" + String.join("、", lostItems));
            }
        }

        List<Long> assignedPeople = new ArrayList<>();
        for (PaTaskVO.RelaunchRaterItem ri : items) {
            ri.getPeople().forEach(p -> {
                if (!assignedPeople.contains(p.getResourceId())) {
                    assignedPeople.add(p.getResourceId());
                }
            });
        }
        // 已经不在人员表的人，上面 loadPeople 已经单独说过一次，这里不重复算
        List<Long> droppedButAlive = raterIdOf.keySet().stream()
                .filter(people::containsKey)
                .filter(id -> !assignedPeople.contains(id))
                .toList();
        if (!droppedButAlive.isEmpty()) {
            warnings.add("原任务有 " + droppedButAlive.size()
                    + " 位 360 测评人带不出来（他们只被指派到已删除或已取消 360 的项），请重新确认名单");
        }
        if (!raterIdOf.isEmpty() && assignedPeople.isEmpty()) {
            warnings.add("原任务的 360 测评人一个都没带出来，请重新选择");
        }

        draft.setRater360Items(items);
        draft.setWarnings(warnings);
        log.debug("重新发起预填 taskId={}：年度={}, 被测人={}, 岗位={}, 360 {} 位, 项 {} 个{}",
                taskId, draft.getYear(), draft.getResourceId(), draft.getPostId(),
                assignedPeople.size(), items.size(), warnings.isEmpty() ? "" : "，提示 " + warnings.size() + " 条");
        return draft;
    }

    /**
     * 按原任务重新发起（2026-11-25）。
     *
     * <p><b>为什么不在这里直接拿旧参数调一次 create</b>：本接口收的是「页面确认后的参数」。
     * 页面会把预填值摆出来给人看、可能改过（换年度、换岗位、补人），
     * 真正要发的是人确认过的那一份，而不是库里旧的那一份。
     * 复用 {@code create} 意味着「重复发起保护 / 人员可登录性 / 部门一致性」一条不少地重跑一遍。</p>
     *
     * <p>成功之后回填旧任务的 {@code replaced_by_task_id}：撤回 + 重发之后列表上是两行，
     * 没有这条线索就查不出前后关系（旧行状态 4、新行状态 0，除了备注看不出是一回事）。
     * 这一步失败不影响重发本身 —— 任务已经发出去了，关系丢了可以事后补。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public PaTaskVO.CreateResult relaunch(Long taskId, PaTaskDTO.CreateRequest req) {
        TaskHead head = loadTask(taskId);
        requireOperable(head);
        requireVoided(head);

        PaTaskVO.CreateResult created = taskService.create(req);
        try {
            jdbc.update("UPDATE uf_assess_task SET replaced_by_task_id = ?, update_time = SYSDATETIME()" +
                    " WHERE id = ?", created.getTaskId(), taskId);
        } catch (Exception e) {
            log.warn("回填 replaced_by_task_id 失败 taskId={}: {}", taskId, e.getMessage());
        }
        log.info("按原任务重新发起 taskId={} → 新 taskId={}", taskId, created.getTaskId());
        return created;
    }

    /** 只允许对「已撤回」任务重新发起：进行中的再发一次会撞重复发起保护，已完成的不该重来 */
    private void requireVoided(TaskHead head) {
        if (head.status == TASK_VOIDED) {
            return;
        }
        throw new BusinessException(ERR_STATE_INVALID,
                "只有已撤回的任务可以重新发起，当前状态：" + STATUS_NAMES.getOrDefault(head.status, "未知"));
    }

    /** 一批人 → 姓名与组织信息；查不到的人写一条 warning，不静默消失 */
    private Map<Long, PaTaskVO.RelaunchPerson> loadPeople(java.util.Collection<Long> resourceIds,
                                                         List<String> warnings) {
        Map<Long, PaTaskVO.RelaunchPerson> out = new LinkedHashMap<>();
        if (resourceIds.isEmpty()) {
            return out;
        }
        String in = String.join(",", java.util.Collections.nCopies(resourceIds.size(), "?"));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.id, r.lastname, r.departmentid, d.departmentmark AS dept_name," +
                "       s.subcompanyname AS company_name" +
                " FROM HrmResource r" +
                " LEFT JOIN HrmDepartment d ON d.id = r.departmentid" +
                " LEFT JOIN HrmSubCompany s ON s.id = d.subcompanyid1" +
                " WHERE r.id IN (" + in + ")", resourceIds.toArray());
        List<String> missing = new ArrayList<>();
        for (Long id : resourceIds) {
            Map<String, Object> hit = rows.stream()
                    .filter(r -> num(r.get("id")) == id).findFirst().orElse(null);
            if (hit == null) {
                missing.add("人员 #" + id);
                continue;
            }
            PaTaskVO.RelaunchPerson p = new PaTaskVO.RelaunchPerson();
            p.setResourceId(id);
            p.setName(str(hit.get("lastname")));
            p.setDepartmentId(hit.get("departmentid") == null ? null : num(hit.get("departmentid")));
            p.setDepartmentName(str(hit.get("dept_name")));
            p.setCompanyName(str(hit.get("company_name")));
            out.put(id, p);
        }
        if (!missing.isEmpty()) {
            warnings.add("以下 360 测评人已不在人员表：" + String.join("、", missing));
        }
        return out;
    }

    /** 类别 id → 类别名（发起页那张表要按类别分组显示） */
    private Map<Long, String> categoryNameOf(List<PaItem> items) {
        List<Long> ids = items.stream().map(PaItem::getCategoryId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT id, category_name FROM uf_pa_category WHERE id IN (" + in + ")", ids.toArray())) {
            out.put(num(r.get("id")), str(r.get("category_name")));
        }
        return out;
    }

    /**
     * 能力项 id → 名字，<b>不看启用状态</b>。
     *
     * <p>专供「原任务指派过、但现在已经不可用」的警告文案：那些项正是被停用/删掉的，
     * 按正常查询（status=1）根本查不到，警告里就只能写 ID —— 而 HR 手上没有项 ID，
     * 说了等于没说。</p>
     */
    private Map<Long, String> itemNamesOf(List<Long> itemIds) {
        Map<Long, String> out = new HashMap<>();
        if (itemIds.isEmpty()) {
            return out;
        }
        String in = String.join(",", java.util.Collections.nCopies(itemIds.size(), "?"));
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT id, item_name FROM uf_pa_item WHERE id IN (" + in + ")", itemIds.toArray())) {
            out.put(num(r.get("id")), str(r.get("item_name")));
        }
        return out;
    }

    private static String nullToDash(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }

    // ================================================================ 列表 / 详情

    @Override
    public Map<String, Object> list(PaTaskOpDTO.TaskQuery q) {
        long dimensionId = DimensionContext.getOrDefault();
        StringBuilder where = new StringBuilder(" WHERE t.dimension_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(dimensionId);
        if (q.getYear() != null) {
            where.append(" AND p.year = ?");
            args.add(q.getYear());
        }
        if (q.getStatus() != null) {
            where.append(" AND t.status = ?");
            args.add(q.getStatus());
        } else {
            // 未指定状态时默认隐藏作废任务，列表只留进行中与已完成。
            where.append(" AND t.status IN (" + TASK_RUNNING + ", " + TASK_DONE + ")");
        }
        if (q.getDepartmentId() != null) {
            where.append(" AND t.department_id = ?");
            args.add(q.getDepartmentId());
        }
        if (q.getResourceId() != null) {
            // 人员自动补全点选（2026-12-29）：精确到人。与 keyword 是两个独立条件，叠加不过滤
            where.append(" AND t.resource_id = ?");
            args.add(q.getResourceId());
        }
        if (q.getKeyword() != null && !q.getKeyword().isBlank()) {
            where.append(" AND (h.lastname LIKE ? OR h.workcode LIKE ?)");
            String like = "%" + q.getKeyword().trim() + "%";
            args.add(like);
            args.add(like);
        }

        String from = " FROM uf_assess_task t" +
                " JOIN uf_assess_period p ON p.id = t.period_id" +
                " LEFT JOIN HrmResource h ON h.id = t.resource_id" +
                " LEFT JOIN HrmDepartment dept ON dept.id = t.department_id" +
                " LEFT JOIN uf_assess_dimension d ON d.id = t.dimension_id" +
                " LEFT JOIN HrmResource lh ON lh.id = t.leader_resource_id" +
                " LEFT JOIN uf_pa_sheet s ON s.id = t.sheet_id";

        Integer total = jdbc.queryForObject("SELECT COUNT(*)" + from + where, Integer.class, args.toArray());

        int page = q.getPage() == null ? 1 : Math.max(1, q.getPage());
        int size = q.getSize() == null ? 20 : Math.max(1, q.getSize());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add((page - 1) * size);
        pageArgs.add(size);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.id AS task_id, t.sheet_id, t.resource_id, t.status, t.rating_count, t.client_count," +
                "       t.leader_resource_id, t.remark, t.void_reason, t.create_time," +
                "       p.year, d.dimension_name, h.lastname AS target_name," +
                "       dept.departmentname AS dept_name, lh.lastname AS leader_name," +
                "       s.post_id, s.post_name, s.total_score, s.band_name," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id) AS rater_total," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id AND r.status = 1) AS submitted_count," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id" +
                "          AND r.rater_type = 'SELF' AND r.status = 0) AS self_pending" +
                from + where
                // 排序（2026-12-29）：这页的定位是盯进度催办。进行中（status=0）排最前，
                // 已完成（status=2）/已撤回（status=4）沉底；进行中组内完成进度低的在前
                // （最该催的浮到显眼处），同进度按发起倒序（新发的在前）。
                // 进度 = 1.0*submitted/rater_total（1.0* 防整数除法截断），
                // NULLIF 防除零（纯保险——每任务至少有自评，rater_total ≥ 1）。
                // SELECT 别名（submitted_count 等）不能出现在 ORDER BY 的表达式里
                // （H2/SQL Server 均如此），所以这里内联重写两个子查询。
                // 低并发 HR 页面，活排序正反映真实进度，分页位置随提交变化是预期行为。
                + " ORDER BY t.status ASC, (1.0 * (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id AND r.status = 1))"
                + "        / NULLIF((SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id), 0) ASC, t.id DESC"
                + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY",
                pageArgs.toArray());

        List<PaTaskVO.TaskItem> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            items.add(toTaskItem(r));
        }
        Map<String, Object> out = new HashMap<>();
        out.put("items", items);
        out.put("total", total == null ? 0 : total);
        out.put("page", page);
        out.put("size", size);
        return out;
    }

    @Override
    public PaTaskVO.TaskDetail detail(Long taskId) {
        TaskHead head = loadTask(taskId);
        requireSameDimension(head);

        Map<String, Object> row = taskHeadRow(taskId);
        PaTaskVO.TaskDetail detail = new PaTaskVO.TaskDetail();
        detail.setTask(toTaskItem(taskRow(taskId)));

        List<Map<String, Object>> raters = jdbc.queryForList(
                "SELECT r.id, r.rater_type, r.rater_resource_id, r.status, r.submit_time, r.remind_count," +
                "       r.last_remind_time, r.draft_json, r.comment, h.lastname AS rater_name," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater_item ri WHERE ri.rater_id = r.id) AS item_count" +
                " FROM uf_assess_task_rater r LEFT JOIN HrmResource h ON h.id = r.rater_resource_id" +
                " WHERE r.task_id = ? ORDER BY CASE r.rater_type WHEN 'SELF' THEN 1 WHEN 'LEADER' THEN 2 ELSE 3 END, r.id",
                taskId);
        List<PaTaskVO.RaterProgress> list = new ArrayList<>();
        for (Map<String, Object> r : raters) {
            PaTaskVO.RaterProgress p = new PaTaskVO.RaterProgress();
            p.setRaterId(num(r.get("id")));
            p.setRaterType(str(r.get("rater_type")));
            p.setRaterTypeName(RATER_TYPE_NAMES.getOrDefault(str(r.get("rater_type")), ""));
            p.setRaterResourceId(num(r.get("rater_resource_id")));
            p.setRaterName(str(r.get("rater_name")));
            p.setStatus(intOf(r.get("status")));
            p.setStatusName(raterStatusName(intOf(r.get("status"))));
            p.setSubmitTime(toTime(r.get("submit_time")));
            p.setRemindCount(intOf(r.get("remind_count")));
            p.setLastRemindTime(toTime(r.get("last_remind_time")));
            p.setHasDraft(r.get("draft_json") != null);
            // 只有 360 有「按项指派」的概念；自评/上级评的是身份对应的全部项，留 null 让前端不显示项数
            int assigned = intOf(r.get("item_count"));
            p.setItemCount("RATER360".equals(p.getRaterType()) && assigned > 0 ? assigned : null);
            list.add(p);
        }
        detail.setRaters(list);
        detail.getTask().setRaterTotal(list.size());
        detail.getTask().setSubmittedCount((int) list.stream()
                .filter(p -> p.getStatus() != null && p.getStatus() == RATER_SUBMITTED).count());
        log.debug("任务详情 taskId={}, year={}, 评价人 {}{}", taskId, row.get("year"), list.size(),
                row.get("post_name") == null ? "" : "，岗位 " + row.get("post_name"));
        return detail;
    }

    @Override
    public List<PaTaskVO.MyTaskItem> myTasks(Integer year) {
        LoginUser user = UserContext.currentOrNull();
        if (user == null || user.resourceId() == null) {
            throw new BusinessException(ERR_FORBIDDEN, "请先登录");
        }
        List<Object> args = new ArrayList<>();
        args.add(user.resourceId());
        String yearFilter = "";
        if (year != null) {
            yearFilter = "   AND p.year = ?";
            args.add(year);
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT tr.id AS rater_task_id, tr.access_token, tr.rater_type, tr.status AS rater_status," +
                "       t.id AS task_id, t.status AS task_status, p.year, t.resource_id AS target_resource_id," +
                "       h.lastname AS target_name, d.dimension_name, dept.departmentname AS dept_name" +
                " FROM uf_assess_task_rater tr" +
                " JOIN uf_assess_task t ON t.id = tr.task_id" +
                " JOIN uf_assess_period p ON p.id = t.period_id" +
                " LEFT JOIN HrmResource h ON h.id = t.resource_id" +
                " LEFT JOIN uf_assess_dimension d ON d.id = t.dimension_id" +
                " LEFT JOIN HrmDepartment dept ON dept.id = h.departmentid" +
                " WHERE tr.rater_resource_id = ?" +
                "   AND tr.status IN (0, 1)" +          // 未作废（已撤回的在 SQL 层就滤掉）
                "   AND t.status IN (0, 2)" +
                // 年度关闭后不再出现待办：关闭 = 该年度数据定稿，未提交的不该再被催着填。
                // 已提交的（tr.status=1）保留 —— 评价人可能想回头查自己当初怎么评的。
                "   AND (p.status = 0 OR tr.status = 1)" +
                yearFilter +
                " ORDER BY t.status ASC, p.year DESC, t.id DESC",
                args.toArray());

        List<PaTaskVO.MyTaskItem> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            PaTaskVO.MyTaskItem m = new PaTaskVO.MyTaskItem();
            m.setRaterTaskId(num(r.get("rater_task_id")));
            m.setTaskId(num(r.get("task_id")));
            m.setTargetName(str(r.get("target_name")));
            m.setDeptName(str(r.get("dept_name")));
            m.setYear(intOf(r.get("year")));
            m.setDimensionName(str(r.get("dimension_name")));
            m.setRaterType(str(r.get("rater_type")));
            m.setRaterTypeName(RATER_TYPE_NAMES.getOrDefault(str(r.get("rater_type")), ""));
            m.setRaterStatus(intOf(r.get("rater_status")));
            m.setTaskStatus(intOf(r.get("task_status")));
            m.setAccessToken(str(r.get("access_token")));
            m.setPath("/pa/assess-fill/" + str(r.get("access_token")));
            m.setStatusText(myStatusText(intOf(r.get("task_status")), intOf(r.get("rater_status")),
                    str(r.get("rater_type"))));
            out.add(m);
        }
        return out;
    }

    /**
     * 「我的评价」状态文案。任务已完成 + 自评未交（2026-12-29）：不再笼统说「已完成」——
     * 那会让自评人以为没自己的事了；明确说「待自评」，配合填写页的补交提示把人带回来。
     */
    private static String myStatusText(int taskStatus, int raterStatus, String raterType) {
        if (taskStatus == TASK_DONE) {
            return raterStatus != RATER_SUBMITTED && "SELF".equals(raterType)
                    ? "待自评补交" : "已完成";
        }
        return raterStatus == RATER_SUBMITTED ? "已提交 · 等待其他评价人" : "待评价";
    }

    /**
     * 待办催办（2027-01，只读）：一行 = 一位还没评完的评价人，待办项 = 他没评完的被测人。
     *
     * <p>口径与「我的测评」真待办一致（myTasks 同款过滤）：
     * 任务进行中（t.status=0）+ 年度未关闭（p.status=0）+ 评价人未提交（tr.status=0）。
     * 已提交等待别人的不算欠账；已作废（tr.status=3）、已撤回（t.status=4）、
     * 年度已关闭（p.status=1）都不在催办范围。维度隔离与任务列表同款：显式 WHERE t.dimension_id。</p>
     *
     * <p>部门/公司过滤：部门节点精确匹配评价人的 departmentid；公司节点把
     * HrmSubCompany 子树先在内存里展开（全库分部几十行），再连 HrmDepartment 圈出部门集合。
     * 排序（2027-01-02 用户定）：本维度的人最前，其次其他维度（按维度名），无维度最后；
     * 组内欠得多在前、同数按姓名。</p>
     */
    @Override
    public List<PaTaskVO.PendingUrgeItem> pendingUrge(PaTaskOpDTO.PendingUrgeQuery query) {
        long dimensionId = DimensionContext.getOrDefault();

        // 公司节点 → 部门集合：先拿分部子树（含自身），再圈出挂在这些分部下的部门
        String deptFilter = "";
        List<Object> args = new ArrayList<>();
        args.add(dimensionId);
        if (query != null && query.getDepartmentId() != null) {
            deptFilter = "   AND rh.departmentid = ?";
            args.add(query.getDepartmentId());
        } else if (query != null && query.getSubcompanyId() != null) {
            List<Long> subIds = subcompanySubtree(query.getSubcompanyId());
            if (subIds.isEmpty()) {
                return List.of(); // 不存在的分部：没有可比对的子树，直接空列表
            }
            String placeholders = String.join(",", java.util.Collections.nCopies(subIds.size(), "?"));
            deptFilter = "   AND rh.departmentid IN (SELECT id FROM HrmDepartment WHERE subcompanyid1 IN (" +
                    placeholders + "))";
            args.addAll(subIds);
        }

        // 待办明细行：评价人 × 被测人。一条行 = 一笔没交的评价。
        // rater_status=0 即未提交；SELF 也在内 —— 自评没交同样是管理员要催的欠账。
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT tr.rater_resource_id, rh.lastname AS rater_name, rh.departmentid AS rater_dept_id," +
                "       rdept.departmentname AS rater_dept_name, rsub.id AS rater_subcompany_id," +
                "       th.lastname AS target_name" +
                " FROM uf_assess_task_rater tr" +
                " JOIN uf_assess_task t ON t.id = tr.task_id" +
                " JOIN uf_assess_period p ON p.id = t.period_id" +
                " JOIN HrmResource rh ON rh.id = tr.rater_resource_id" +
                " JOIN HrmResource th ON th.id = t.resource_id" +
                " LEFT JOIN HrmDepartment rdept ON rdept.id = rh.departmentid" +
                " LEFT JOIN HrmSubCompany rsub ON rsub.id = rdept.subcompanyid1" +
                " WHERE t.dimension_id = ?" +
                "   AND t.status = 0" +
                "   AND p.status = 0" +
                "   AND tr.status = 0" +
                deptFilter +
                " ORDER BY tr.rater_resource_id, t.resource_id",
                args.toArray());

        // 评价人所属维度名（2027-01-02 用户定，替代公司列）：「人属于哪个维度」没有直接字段，
        // 走维度授权表反查。授权语义与 AssessDimensionServiceImpl#isAuthorizedFor 一致：
        // 授权分部（auth_type=1）**含全部下级子分部**（子树展开）；
        // 排除分部（auth_type=3）同样含下级，从授权范围里挖掉 ——
        // 上一版只做 auth_id 精确匹配，挂在被授权分部下级的人全查成 null，页面大量显示「—」。
        // 一个分部落在多个维度范围时优先取当前维度（管理员看的就是本维度视角）。
        Map<Long, String> dimensionNameOfSub = dimensionNameOfSubcompany(dimensionId);
        String[] currentDimensionName = {dimensionNameOfSub.get(CURRENT_DIM_MARKER)};

        // 按评价人聚合：LinkedHashMap 保持「欠得多在前」排序前先按人归组
        Map<Long, PaTaskVO.PendingUrgeItem> byRater = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            long raterId = num(r.get("rater_resource_id"));
            PaTaskVO.PendingUrgeItem item = byRater.computeIfAbsent(raterId, k -> {
                PaTaskVO.PendingUrgeItem it = new PaTaskVO.PendingUrgeItem();
                it.setRaterResourceId(raterId);
                it.setRaterName(str(r.get("rater_name")));
                Object deptId = r.get("rater_dept_id");
                it.setDepartmentId(deptId == null ? null : num(deptId));
                it.setDeptName(str(r.get("rater_dept_name")));
                Object subId = r.get("rater_subcompany_id");
                it.setDimensionName(subId == null ? null : dimensionNameOfSub.get(num(subId)));
                it.setPendingTargets(new ArrayList<>());
                return it;
            });
            String target = str(r.get("target_name"));
            // 同一评价人对同一被测人可能被撤回重发多次 → 按姓名去重，列表展示不重复
            if (target != null && !item.getPendingTargets().contains(target)) {
                item.getPendingTargets().add(target);
            }
        }

        List<PaTaskVO.PendingUrgeItem> out = new ArrayList<>(byRater.values());
        // 排序（2027-01-02 用户定，替代公司分组）：本维度的人排最前（王国栋在公司、维度都是本集团），
        // 其次其他维度的人（按维度名排），无维度（分部没被授权，纯外公司来评）最后；
        // 组内仍是欠得多在前（最该催的浮上面），同数按姓名。
        out.sort(java.util.Comparator
                .comparingInt((PaTaskVO.PendingUrgeItem it) -> {
                    if (it.getDimensionName() == null) {
                        return 2;
                    }
                    return it.getDimensionName().equals(currentDimensionName[0]) ? 0 : 1;
                })
                .thenComparing(it -> it.getDimensionName() == null ? "￿" : it.getDimensionName())
                .thenComparing(it -> -it.getPendingTargets().size())
                .thenComparing(it -> it.getRaterName() == null ? "" : it.getRaterName()));
        out.forEach(it -> it.setPendingCount(it.getPendingTargets().size()));
        return out;
    }

    /**
     * 分部子树（含自身）：HrmSubCompany 全量几十行，一次拉回内存沿上级链归并，
     * 不做递归 SQL。与 EcologyDataController#listSubCompanyTree 同样的「整表进内存」思路。
     */
    /**
     * dimensionNameOfSub 的保留 key：存放「当前维度」的名字，供排序判「本维度」用。
     * 真实分部 id 从正数开始，0 不会撞。
     */
    private static final long CURRENT_DIM_MARKER = 0L;

    /**
     * 分部 id → 所属维度名（2027-01-02，待办催办维度列/排序用）。
     *
     * <p>授权语义与 {@code AssessDimensionServiceImpl#isAuthorizedFor} 同款（2026-10-22 子树匹配、
     * sql/59 排除分部）：</p>
     * <ol>
     *   <li>授权分部（auth_type=1）<b>含全部下级子分部</b>——分部全量几十行，整表进内存
     *       按直接下级展开子树，不递归 SQL；</li>
     *   <li>排除分部（auth_type=3）同样<b>含下级</b>，先算排除子树再从每个授权子树里扣——
     *       扣减作用在展开后的集合上，与「排除父分部、其下另有被授权子分部」的配置顺序无关；</li>
     *   <li>同分部命中多个维度时<b>当前维度优先</b>（管理员看的就是本维度视角），
     *       其余维度按 auth_id 升序取第一个，保证同一数据多查几次结果稳定；</li>
     *   <li>key={@link #CURRENT_DIM_MARKER} 存当前维度名，排序判「本维度」直接取，不再二次查询。</li>
     * </ol>
     */
    private Map<Long, String> dimensionNameOfSubcompany(long currentDim) {
        Map<Long, String> result = new HashMap<>();
        // 授权/排除行 + 维度名一次拉齐；deleted 维度不出现在结果里（join 内联过滤）
        Map<Long, Long> dimensionOfAuth = new LinkedHashMap<>(); // auth_id → 维度id（auth_type=1，按行序）
        List<long[]> excluded = new ArrayList<>();               // auth_type=3 的 auth_id
        Map<Long, String> dimNames = new HashMap<>();
        jdbc.query("SELECT a.auth_id, a.auth_type, a.dimension_id, d.dimension_name" +
                        " FROM uf_assess_dimension_auth a" +
                        " JOIN uf_assess_dimension d ON d.id = a.dimension_id AND d.deleted = 0",
                rs -> {
                    long authId = rs.getLong("auth_id");
                    int type = rs.getInt("auth_type");
                    long dimId = rs.getLong("dimension_id");
                    dimNames.putIfAbsent(dimId, rs.getString("dimension_name"));
                    if (type == AssessDimensionAuth.TYPE_SUBCOMPANY) {
                        dimensionOfAuth.putIfAbsent(authId, dimId);
                    } else if (type == AssessDimensionAuth.TYPE_EXCLUDED_SUBCOMPANY) {
                        excluded.add(new long[]{authId, dimId});
                    }
                });

        if (dimensionOfAuth.isEmpty() && excluded.isEmpty()) {
            return result;
        }
        // 子树展开：分部表全量进内存（与 EcologyDataController#listSubCompanyTree 同思路）
        Map<Long, List<Long>> children = new HashMap<>();
        jdbc.query("SELECT id, supsubcomid FROM HrmSubCompany WHERE COALESCE(canceled, 0) = 0", rs -> {
            long id = rs.getLong("id");
            Object sup = rs.getObject("supsubcomid");
            if (sup == null) {
                return;
            }
            long parentId = ((Number) sup).longValue();
            if (parentId != 0L) {
                children.computeIfAbsent(parentId, k -> new ArrayList<>()).add(id);
            }
        });

        Set<Long> excludedSubtree = new HashSet<>();
        for (long[] e : excluded) {
            collectSubcompanySubtree(e[0], children, excludedSubtree);
        }
        // 当前维度名先记下（无论有没有授权行，排序段判空要用）
        if (dimNames.containsKey(currentDim)) {
            result.put(CURRENT_DIM_MARKER, dimNames.get(currentDim));
        }
        dimensionOfAuth.forEach((root, dimId) -> {
            Set<Long> subtree = new HashSet<>();
            collectSubcompanySubtree(root, children, subtree);
            subtree.removeAll(excludedSubtree);
            for (Long subId : subtree) {
                // 当前维度压过先放的其他维度；同维度多授权根天然幂等
                if (dimId == currentDim || !result.containsKey(subId)) {
                    result.put(subId, dimNames.get(dimId));
                }
            }
        });
        return result;
    }

    /** 收集 root 及全部下级分部 id（visited 兼做环检测，与 AssessDimensionServiceImpl#collectSubtree 同款） */
    private static void collectSubcompanySubtree(Long root, Map<Long, List<Long>> children, Set<Long> visited) {
        if (root == null || root == 0L || !visited.add(root)) {
            return;
        }
        for (Long child : children.getOrDefault(root, List.of())) {
            collectSubcompanySubtree(child, children, visited);
        }
    }

    private List<Long> subcompanySubtree(long rootId) {
        List<Map<String, Object>> all = jdbc.queryForList(
                "SELECT id, supsubcomid FROM HrmSubCompany WHERE ISNULL(canceled, 0)=0");
        Map<Long, Long> parentOf = new HashMap<>();
        for (Map<String, Object> r : all) {
            Object sup = r.get("supsubcomid");
            parentOf.put(num(r.get("id")), sup == null ? 0L : num(sup));
        }
        // 自身 + 所有上级指向 rootId 的后代；用反向遍历（每个节点的父链逐个爬）防环
        List<Long> out = new ArrayList<>();
        out.add(rootId);
        for (Long id : parentOf.keySet()) {
            Long cur = id;
            int guard = 0;
            while (cur != null && cur != 0L && guard++ < 64) {
                if (cur == rootId) {
                    if (id != rootId) {
                        out.add(id);
                    }
                    break;
                }
                cur = parentOf.get(cur);
            }
        }
        return out;
    }

    // ================================================================ 私有

    private Map<String, Object> taskRow(Long taskId) {
        return jdbc.queryForMap(
                "SELECT t.id AS task_id, t.sheet_id, t.resource_id, t.status, t.rating_count, t.client_count," +
                "       t.leader_resource_id, t.remark, t.void_reason, t.create_time," +
                "       p.year, d.dimension_name, h.lastname AS target_name," +
                "       dept.departmentname AS dept_name, lh.lastname AS leader_name," +
                "       s.post_id, s.post_name, s.total_score, s.band_name," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id) AS rater_total," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id AND r.status = 1) AS submitted_count," +
                "       (SELECT COUNT(*) FROM uf_assess_task_rater r WHERE r.task_id = t.id" +
                "          AND r.rater_type = 'SELF' AND r.status = 0) AS self_pending" +
                " FROM uf_assess_task t" +
                " JOIN uf_assess_period p ON p.id = t.period_id" +
                " LEFT JOIN HrmResource h ON h.id = t.resource_id" +
                " LEFT JOIN HrmDepartment dept ON dept.id = t.department_id" +
                " LEFT JOIN uf_assess_dimension d ON d.id = t.dimension_id" +
                " LEFT JOIN HrmResource lh ON lh.id = t.leader_resource_id" +
                " LEFT JOIN uf_pa_sheet s ON s.id = t.sheet_id" +
                " WHERE t.id = ?", taskId);
    }

    private Map<String, Object> taskHeadRow(Long taskId) {
        return jdbc.queryForMap(
                "SELECT t.id, t.status, t.void_reason, t.create_time, p.year," +
                "       h.lastname AS target_name, s.post_name, s.total_score, s.band_name" +
                " FROM uf_assess_task t" +
                " JOIN uf_assess_period p ON p.id = t.period_id" +
                " LEFT JOIN HrmResource h ON h.id = t.resource_id" +
                " LEFT JOIN uf_pa_sheet s ON s.id = t.sheet_id" +
                " WHERE t.id = ?", taskId);
    }

    private PaTaskVO.TaskItem toTaskItem(Map<String, Object> r) {
        PaTaskVO.TaskItem item = new PaTaskVO.TaskItem();
        item.setTaskId(num(r.get("task_id")));
        item.setSheetId(r.get("sheet_id") == null ? null : num(r.get("sheet_id")));
        item.setYear(intOf(r.get("year")));
        item.setResourceId(num(r.get("resource_id")));
        /** 岗位 id（补加 360 测评人弹窗按它拉能力项清单；2026-12-05） */
        item.setPostId(r.get("post_id") == null ? null : num(r.get("post_id")));
        item.setTargetName(str(r.get("target_name")));
        item.setDeptName(str(r.get("dept_name")));
        item.setPostName(str(r.get("post_name")));
        item.setDimensionName(str(r.get("dimension_name")));
        item.setStatus(intOf(r.get("status")));
        item.setStatusName(STATUS_NAMES.getOrDefault(intOf(r.get("status")), "未知"));
        item.setSelfPending(intOf(r.get("self_pending")) > 0);
        item.setItemCount(intOf(r.get("rating_count")));
        item.setRater360Count(intOf(r.get("client_count")));
        item.setRaterTotal(intOf(r.get("rater_total")));
        item.setSubmittedCount(intOf(r.get("submitted_count")));
        item.setLeaderResourceId(r.get("leader_resource_id") == null ? null : num(r.get("leader_resource_id")));
        item.setLeaderName(str(r.get("leader_name")));
        item.setRemark(str(r.get("remark")));
        item.setVoidReason(str(r.get("void_reason")));
        item.setCreateTime(toTime(r.get("create_time")));
        item.setTotalScore(dec(r.get("total_score")));
        item.setBandName(str(r.get("band_name")));
        return item;
    }

    private PaTaskVO.SheetAfter sheetAfter(long sheetId) {
        Map<String, Object> s = jdbc.queryForMap(
                "SELECT id, status, total_score, band_name FROM uf_pa_sheet WHERE id = ?", sheetId);
        PaTaskVO.SheetAfter after = new PaTaskVO.SheetAfter();
        after.setSheetId(num(s.get("id")));
        after.setStatus(intOf(s.get("status")));
        after.setTotalScore(dec(s.get("total_score")));
        after.setBandName(str(s.get("band_name")));
        return after;
    }

    private int submittedCount(long taskId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM uf_assess_task_rater WHERE task_id = ? AND submit_time IS NOT NULL",
                Integer.class, taskId);
        return n == null ? 0 : n;
    }

    /** 权限 + 维度归属校验：维度授权由 DimensionContextFilter 在入口完成 */
    private void requireOperable(TaskHead head) {
        requireSameDimension(head);
        LoginUser user = UserContext.currentOrNull();
        if (user == null || user.resourceId() == null) {
            throw new BusinessException(ERR_FORBIDDEN, "请先登录");
        }
    }

    private void requireSameDimension(TaskHead head) {
        if (head.dimensionId != DimensionContext.getOrDefault()) {
            // 不暴露「任务存在但你没权限」，统一按不存在处理
            throw new BusinessException(ERR_TASK_NOT_FOUND, "任务不存在");
        }
    }

    /**
     * 已封存的页面不允许撤回 / 重算（sql/64）。
     *
     * <p>这两个动作都会改写分数或把页面清空，而封存快照里存的是封存那一刻的分数 ——
     * 放行就等于让「已封存」那一份与库里真实数据悄悄分叉，而本人看到的永远是旧的那份。
     * 要求先解除封存，是把「要不要改动已确认的报告」变成一次明确的决定。</p>
     */
    private void requireNotSealed(long sheetId) {
        Integer seal = jdbc.queryForObject(
                "SELECT seal_status FROM uf_pa_sheet WHERE id = ?", Integer.class, sheetId);
        if (seal != null && seal == 1) {
            throw new BusinessException(ERR_SHEET_SEALED, "该报告已封存，请先在测评报告页解除封存再操作");
        }
    }

    private TaskHead loadTask(Long taskId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT t.id, t.sheet_id, t.period_id, t.dimension_id, t.status" +
                " FROM uf_assess_task t WHERE t.id = ?", taskId);
        if (rows.isEmpty()) {
            throw new BusinessException(ERR_TASK_NOT_FOUND, "任务不存在");
        }
        Map<String, Object> r = rows.get(0);
        TaskHead h = new TaskHead();
        h.taskId = num(r.get("id"));
        h.sheetId = num(r.get("sheet_id"));
        h.periodId = num(r.get("period_id"));
        h.dimensionId = num(r.get("dimension_id"));
        h.status = intOf(r.get("status"));
        return h;
    }

    private static String raterStatusName(int status) {
        return switch (status) {
            case 0 -> "待评价";
            case 1 -> "已提交";
            case 3 -> "已作废";
            default -> "未知";
        };
    }

    private long currentOperatorId() {
        LoginUser user = UserContext.currentOrNull();
        return user == null || user.resourceId() == null ? 0L : user.resourceId();
    }

    private static LocalDateTime toTime(Object o) {
        if (o instanceof LocalDateTime t) {
            return t;
        }
        if (o instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        return null;
    }

    private static long num(Object o) {
        return o == null ? 0L : ((Number) o).longValue();
    }

    private static int intOf(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }

    private static BigDecimal dec(Object o) {
        if (o == null) {
            return null;
        }
        return o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    /** 任务头字段（避免 detail/list 反复查同一批列） */
    /** 与 PaTaskServiceImpl.newToken 同规格：32 字节 SecureRandom → Base64URL 无填充 */
    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom TOKEN_RANDOM = new SecureRandom();

    private static String newToken() {
        byte[] buf = new byte[TOKEN_BYTES];
        TOKEN_RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    private static class TaskHead {
        long taskId;
        long sheetId;
        long periodId;
        long dimensionId;
        int status;
    }
}
