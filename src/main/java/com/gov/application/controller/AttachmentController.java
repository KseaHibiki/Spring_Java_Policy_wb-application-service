package com.gov.application.controller;

import com.gov.application.dto.AttachmentVO;
import com.gov.application.entity.Attachment;
import com.gov.application.service.AttachmentService;
import com.gov.common.response.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 附件控制器：文件上传、下载、查询。
 */
@Tag(name = "附件管理")
@RestController
@RequestMapping("/application/attachment")
@RequiredArgsConstructor
public class AttachmentController {

    private final AttachmentService attachmentService;

    @Operation(summary = "上传文件(返回文件信息,不入库)")
    @PostMapping("/upload")
    public Result<AttachmentVO> upload(@RequestParam("file") MultipartFile file) {
        return Result.ok(attachmentService.upload(file));
    }

    @Operation(summary = "上传补正材料(关联已有申请)")
    @PostMapping("/{applicationId}/upload")
    public Result<AttachmentVO> uploadForApplication(@PathVariable Long applicationId,
                                                      @RequestParam("file") MultipartFile file) {
        return Result.ok(attachmentService.uploadForApplication(applicationId, file));
    }

    @Operation(summary = "查询某申请的全部附件")
    @GetMapping("/list/{applicationId}")
    public Result<List<AttachmentVO>> list(@PathVariable Long applicationId) {
        return Result.ok(attachmentService.listByApplicationId(applicationId));
    }

    @Operation(summary = "下载附件")
    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        Attachment att = attachmentService.getById(id);
        String fullPath = attachmentService.resolveFullPath(att.getFilePath());
        File file = new File(fullPath);
        if (!file.exists()) {
            return ResponseEntity.notFound().build();
        }
        FileSystemResource resource = new FileSystemResource(file);
        String encodedName = URLEncoder.encode(att.getFileName(), StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encodedName)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(file.length())
                .body(resource);
    }
}
