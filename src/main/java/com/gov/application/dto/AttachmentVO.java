package com.gov.application.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 附件视图对象
 */
@Data
public class AttachmentVO {

    private Long id;
    private Long applicationId;
    private String fileName;
    private String filePath;
    private Long fileSize;
    private String fileType;
    private LocalDateTime createTime;
}
