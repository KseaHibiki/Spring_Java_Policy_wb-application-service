package com.gov.application.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 申请详情视图对象(含附件列表)
 */
@Data
public class ApplicationVO {

    private Long id;
    private String applyNo;
    private Long itemId;
    private String itemName;
    private Long applicantId;
    private String applicantName;
    private String applicantPhone;
    private Long deptId;
    private String formData;
    private Integer status;
    private LocalDateTime submitTime;
    private LocalDateTime finishTime;
    private LocalDateTime createTime;

    /** 附件列表 */
    private List<AttachmentVO> attachments;
}
