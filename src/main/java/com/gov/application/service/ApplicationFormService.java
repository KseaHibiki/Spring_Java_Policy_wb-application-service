package com.gov.application.service;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.date.DatePattern;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.gov.application.dto.ApplicationPageQuery;
import com.gov.application.dto.ApplicationSubmitDTO;
import com.gov.application.dto.ApplicationVO;
import com.gov.application.dto.AttachmentVO;
import com.gov.application.entity.ApplicationForm;
import com.gov.application.feign.ItemFeignClient;
import com.gov.application.mapper.ApplicationFormMapper;
import com.gov.common.api.dto.ApplicationStatusUpdateDTO;
import com.gov.common.api.dto.ApplicationSubmitEvent;
import com.gov.common.api.dto.ItemDTO;
import com.gov.common.context.UserContext;
import com.gov.common.enums.ApplicationStatus;
import com.gov.common.exception.BizException;
import com.gov.common.response.PageResult;
import com.gov.common.response.Result;
import com.gov.common.response.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 申请服务：提交申请、查询、撤回、状态更新。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationFormService {

    private final ApplicationFormMapper applicationMapper;
    private final ItemFeignClient itemFeignClient;
    private final AttachmentService attachmentService;
    private final RabbitTemplate rabbitTemplate;
    private final RedisTemplate<String, Object> redisTemplate;
    private final RedissonClient redissonClient;

    /** 幂等锁 Key 前缀 */
    private static final String IDEMPOTENT_KEY = "gov:idempotent:submit:";
    /** 幂等锁过期时间(秒) */
    private static final long IDEMPOTENT_TTL_SEC = 10;

    /**
     * 获取事项信息（带 Caffeine 本地缓存）。
     * 缓存 10 分钟，减少对 item-service 的 Feign 调用。
     */
    @Cacheable(value = "itemCache", key = "#itemId")
    public ItemDTO getItemWithCache(Long itemId) {
        Result<ItemDTO> itemResult = itemFeignClient.getItemDTO(itemId);
        if (itemResult == null || !itemResult.success() || itemResult.getData() == null) {
            throw new BizException(ResultCode.NOT_FOUND, "事项不存在或已下架");
        }
        return itemResult.getData();
    }

    /**
     * 提交申请：
     * 1. 幂等校验（Redis setIfAbsent 防重复提交）
     * 2. Feign 调用 item-service 校验事项存在且已发布
     * 3. 生成申请编号，创建申请记录(status=1审核中)
     * 4. 批量保存附件
     * 5. 事务提交后发送 MQ 通知（TransactionSynchronization 保证一致性）
     */
    @Transactional
    public ApplicationVO submit(ApplicationSubmitDTO dto) {
        // —— 0. 幂等校验：同一用户对同一事项 10 秒内不可重复提交（Redisson 分布式锁） ——
        Long currentUserId = UserContext.currentUserId();
        String idempotentKey = IDEMPOTENT_KEY + currentUserId + ":" + dto.getItemId();
        RLock idempotentLock = redissonClient.getLock(idempotentKey);
        boolean acquired;
        try {
            acquired = idempotentLock.tryLock(0, IDEMPOTENT_TTL_SEC, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ResultCode.CONFLICT, "请求被中断，请重试");
        }
        if (!acquired) {
            throw new BizException(ResultCode.CONFLICT, "请勿重复提交，请稍后重试");
        }

        // —— 1. 校验事项（带 Caffeine 本地缓存，减少 Feign 调用） ——
        ItemDTO item = getItemWithCache(dto.getItemId());
        if (item.getStatus() == null || item.getStatus() != 1) {
            throw new BizException("该事项未发布，无法申请");
        }

        // —— 2. 创建申请记录 ——
        ApplicationForm app = new ApplicationForm();
        app.setApplyNo(generateApplyNo());
        app.setItemId(item.getId());
        app.setItemName(item.getItemName());
        app.setApplicantId(UserContext.currentUserId());
        app.setApplicantName(UserContext.currentUsername());
        app.setApplicantPhone(dto.getApplicantPhone());
        app.setDeptId(item.getDeptId());
        app.setFormData(dto.getFormData());
        app.setStatus(ApplicationStatus.REVIEWING.getCode());
        app.setSubmitTime(LocalDateTime.now());
        applicationMapper.insert(app);

        // —— 3. 保存附件 ——
        if (dto.getAttachments() != null && !dto.getAttachments().isEmpty()) {
            for (ApplicationSubmitDTO.AttachmentInfo att : dto.getAttachments()) {
                attachmentService.saveAttachment(app.getId(), att.getFileName(),
                        att.getFilePath(), att.getFileSize(), att.getFileType());
            }
        }

        // —— 4. 发送 MQ 消息（事务提交后发送，保证数据一致性） ——
        ApplicationSubmitEvent event = new ApplicationSubmitEvent();
        event.setMessageId(UUID.randomUUID().toString());
        event.setApplicationId(app.getId());
        event.setApplyNo(app.getApplyNo());
        event.setItemId(item.getId());
        event.setItemName(item.getItemName());
        event.setDeptId(item.getDeptId());
        event.setApplicantId(app.getApplicantId());
        event.setApplicantName(app.getApplicantName());
        event.setApprovalType(item.getApprovalType());

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                rabbitTemplate.convertAndSend("gov.topic", "application.submitted", event);
                log.info("申请提交成功(事务已提交)，applyNo={}, 已发送MQ消息", app.getApplyNo());
            }
        });

        return toVO(app);
    }

    /**
     * 分页查询：办事群众只能看自己的申请，工作人员可看全部（支持过滤）。
     */
    public PageResult<ApplicationVO> page(ApplicationPageQuery q) {
        Page<ApplicationForm> page = new Page<>(q.getPageNum(), q.getPageSize());
        LambdaQueryWrapper<ApplicationForm> w = new LambdaQueryWrapper<>();

        // 非管理员/非工作人员只能查自己的
        boolean isCitizen = !UserContext.hasRole("STAFF")
                && !UserContext.hasRole("LEADER")
                && !UserContext.hasRole("ADMIN");
        if (isCitizen) {
            w.eq(ApplicationForm::getApplicantId, UserContext.currentUserId());
        } else {
            w.like(StrUtil.isNotBlank(q.getApplicantName()), ApplicationForm::getApplicantName, q.getApplicantName());
            w.eq(q.getDeptId() != null, ApplicationForm::getDeptId, q.getDeptId());
        }
        w.like(StrUtil.isNotBlank(q.getApplyNo()), ApplicationForm::getApplyNo, q.getApplyNo());
        w.like(StrUtil.isNotBlank(q.getItemName()), ApplicationForm::getItemName, q.getItemName());
        w.eq(q.getStatus() != null, ApplicationForm::getStatus, q.getStatus());
        w.orderByDesc(ApplicationForm::getId);

        applicationMapper.selectPage(page, w);
        List<ApplicationVO> list = page.getRecords().stream()
                .map(this::toVO)
                .collect(Collectors.toList());
        return PageResult.of(q.getPageNum(), q.getPageSize(), page.getTotal(), list);
    }

    /**
     * 申请详情（含附件列表）。
     */
    public ApplicationVO getDetail(Long id) {
        ApplicationForm app = applicationMapper.selectById(id);
        if (app == null) {
            throw new BizException(ResultCode.NOT_FOUND);
        }
        // 办事群众只能查看自己的申请
        checkOwnership(app);
        ApplicationVO vo = toVO(app);
        List<AttachmentVO> attachments = attachmentService.listByApplicationId(id);
        vo.setAttachments(attachments);
        return vo;
    }

    /**
     * 我的申请（办事群众）。
     */
    public PageResult<ApplicationVO> myApplications(Integer pageNum, Integer pageSize) {
        ApplicationPageQuery q = new ApplicationPageQuery();
        q.setPageNum(pageNum);
        q.setPageSize(pageSize);
        return page(q);
    }

    /**
     * 撤回申请：仅申请人本人，仅 0待提交/1审核中 可撤回。
     */
    @Transactional
    public void withdraw(Long id) {
        ApplicationForm app = applicationMapper.selectById(id);
        if (app == null) {
            throw new BizException(ResultCode.NOT_FOUND);
        }
        checkOwnership(app);

        Integer st = app.getStatus();
        if (st != ApplicationStatus.PENDING.getCode() && st != ApplicationStatus.REVIEWING.getCode()) {
            throw new BizException("当前状态不允许撤回");
        }
        // 使用乐观锁：设置 version 字段，MyBatis-Plus 会在 UPDATE 时自动带上 version 条件
        ApplicationForm update = new ApplicationForm();
        update.setId(id);
        update.setVersion(app.getVersion()); // 乐观锁：带上当前版本号
        update.setStatus(ApplicationStatus.WITHDRAWN.getCode());
        update.setFinishTime(LocalDateTime.now());
        int rows = applicationMapper.updateById(update);
        if (rows == 0) {
            throw new BizException(ResultCode.CONFLICT, "申请状态已变更，请刷新后重试");
        }
    }

    /**
     * 更新申请状态（内部接口，由 approval-service 通过 Feign 调用）。
     * 状态流转：1审核中 → 2已通过 / 3已驳回
     * 使用乐观锁：先查出带 version 的记录，再 set 时自动带 version 条件
     */
    @Transactional
    public void updateStatus(Long id, ApplicationStatusUpdateDTO dto) {
        ApplicationForm app = applicationMapper.selectById(id);
        if (app == null) {
            throw new BizException(ResultCode.NOT_FOUND);
        }
        if (app.getStatus() != ApplicationStatus.REVIEWING.getCode()) {
            throw new BizException("当前状态不允许审批操作");
        }
        // 利用乐观锁：MyBatis-Plus 会自动在 UPDATE 时加上 version 条件
        app.setStatus(dto.getStatus());
        app.setFinishTime(LocalDateTime.now());
        int rows = applicationMapper.updateById(app);
        if (rows == 0) {
            throw new BizException(ResultCode.CONFLICT, "申请状态已被其他操作修改，请刷新后重试");
        }
        log.info("申请状态更新(乐观锁): id={}, status={}, approver={}, version={}", id, dto.getStatus(), dto.getApproverName(), app.getVersion());
    }

    // ============================ private ============================

    private void checkOwnership(ApplicationForm app) {
        boolean isStaff = UserContext.hasRole("STAFF")
                || UserContext.hasRole("LEADER")
                || UserContext.hasRole("ADMIN");
        if (!isStaff) {
            Long uid = UserContext.currentUserId();
            if (uid == null || !uid.equals(app.getApplicantId())) {
                throw new BizException(403, "无权查看该申请");
            }
        }
    }

    private String generateApplyNo() {
        return "APP" + DateUtil.format(LocalDateTime.now(), DatePattern.PURE_DATETIME_PATTERN)
                + RandomUtil.randomNumbers(4);
    }

    private ApplicationVO toVO(ApplicationForm app) {
        ApplicationVO vo = new ApplicationVO();
        BeanUtil.copyProperties(app, vo);
        return vo;
    }
}
