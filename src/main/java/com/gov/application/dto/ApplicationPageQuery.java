package com.gov.application.dto;

import lombok.Data;

/**
 * 申请分页查询参数
 */
@Data
public class ApplicationPageQuery {

    private Integer pageNum = 1;
    private Integer pageSize = 10;

    /** 申请编号(模糊) */
    private String applyNo;

    /** 事项名称(模糊) */
    private String itemName;

    /** 申请人姓名(模糊) */
    private String applicantName;

    /** 状态 */
    private Integer status;

    /** 部门ID */
    private Long deptId;
}
