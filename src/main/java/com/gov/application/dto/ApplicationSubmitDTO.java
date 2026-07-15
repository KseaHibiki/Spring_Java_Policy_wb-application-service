package com.gov.application.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 提交申请参数
 */
@Data
public class ApplicationSubmitDTO {

    @NotNull(message = "事项ID不能为空")
    private Long itemId;

    /** 表单数据 JSON */
    private String formData;

    /** 联系电话 */
    private String applicantPhone;

    /** 附件列表(上传接口返回的文件信息) */
    private List<AttachmentInfo> attachments;

    /**
     * 附件信息(由上传接口返回，提交时一并与申请关联入库)
     */
    @Data
    public static class AttachmentInfo {
        private String fileName;
        private String filePath;
        private Long fileSize;
        private String fileType;
    }
}
