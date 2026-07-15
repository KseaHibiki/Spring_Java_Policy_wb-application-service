package com.gov.application.controller;

import com.gov.application.dto.ApplicationPageQuery;
import com.gov.application.dto.ApplicationSubmitDTO;
import com.gov.application.dto.ApplicationVO;
import com.gov.application.service.ApplicationFormService;
import com.gov.common.api.dto.ApplicationStatusUpdateDTO;
import com.gov.common.response.PageResult;
import com.gov.common.response.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 申请表控制器：提交申请、分页/详情查询、撤回、状态更新。
 */
@Tag(name = "申请管理")
@RestController
@RequestMapping("/application/form")
@RequiredArgsConstructor
public class ApplicationFormController {

    private final ApplicationFormService applicationFormService;

    @Operation(summary = "提交申请")
    @PostMapping("/submit")
    public Result<ApplicationVO> submit(@Valid @RequestBody ApplicationSubmitDTO dto) {
        return Result.ok(applicationFormService.submit(dto));
    }

    @Operation(summary = "申请分页查询(办事群众看自己,工作人员看全部)")
    @GetMapping("/page")
    public Result<PageResult<ApplicationVO>> page(ApplicationPageQuery q) {
        return Result.ok(applicationFormService.page(q));
    }

    @Operation(summary = "我的申请")
    @GetMapping("/my")
    public Result<PageResult<ApplicationVO>> my(@RequestParam(defaultValue = "1") Integer pageNum,
                                                @RequestParam(defaultValue = "10") Integer pageSize) {
        return Result.ok(applicationFormService.myApplications(pageNum, pageSize));
    }

    @Operation(summary = "申请详情(含附件列表)")
    @GetMapping("/{id}")
    public Result<ApplicationVO> detail(@PathVariable Long id) {
        return Result.ok(applicationFormService.getDetail(id));
    }

    @Operation(summary = "撤回申请")
    @PutMapping("/{id}/withdraw")
    public Result<Void> withdraw(@PathVariable Long id) {
        applicationFormService.withdraw(id);
        return Result.ok();
    }

    /**
     * 内部接口：由 approval-service 通过 Feign 调用，更新申请状态。
     */
    @Operation(summary = "更新申请状态(内部-审批服务调用)")
    @PutMapping("/{id}/status")
    public Result<Void> updateStatus(@PathVariable Long id,
                                      @RequestBody ApplicationStatusUpdateDTO dto) {
        applicationFormService.updateStatus(id, dto);
        return Result.ok();
    }
}
