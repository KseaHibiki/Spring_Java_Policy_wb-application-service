package com.gov.application.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 申请表实体
 */
@Data
@TableName("application_form")
public class ApplicationForm {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 申请编号(yyyyMMddHHmmss+随机数) */
    private String applyNo;

    /** 事项ID */
    private Long itemId;

    /** 事项名称(冗余) */
    private String itemName;

    /** 申请人ID */
    private Long applicantId;

    /** 申请人姓名 */
    private String applicantName;

    /** 联系电话 */
    private String applicantPhone;

    /** 承办部门ID */
    private Long deptId;

    /** 表单数据 JSON */
    private String formData;

    /** 0待提交 1审核中 2已通过 3已驳回 4已撤回 */
    private Integer status;

    /** 提交时间 */
    private LocalDateTime submitTime;

    /** 办结时间 */
    private LocalDateTime finishTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 乐观锁版本号 */
    @Version
    private Integer version;
}
