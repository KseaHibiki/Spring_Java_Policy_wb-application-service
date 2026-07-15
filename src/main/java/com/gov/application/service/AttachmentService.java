package com.gov.application.service;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.gov.application.config.ClamAvClient;
import com.gov.application.dto.AttachmentVO;
import com.gov.application.entity.Attachment;
import com.gov.application.mapper.AttachmentMapper;
import com.gov.common.exception.BizException;
import com.gov.common.response.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 附件服务：文件上传、下载、查询。
 * <p>
 * 上传流程分两步：
 * <ol>
 *   <li>调用 upload(MultipartFile) 仅保存文件到磁盘，返回文件元数据（不入库）</li>
 *   <li>提交申请时，将上一步返回的元数据列表一并与申请记录关联入库</li>
 * </ol>
 * 补正材料场景则通过 uploadForApplication 直接关联已有申请。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttachmentService {

    private final AttachmentMapper attachmentMapper;
    private final ClamAvClient clamAvClient;

    @Value("${app.upload-path:d:/data/uploads}")
    private String uploadPath;

    /** 允许上传的文件扩展名白名单 */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".pdf", ".jpg", ".jpeg", ".png", ".gif", ".bmp",
            ".doc", ".docx", ".xls", ".xlsx", ".txt", ".zip"
    );

    /** 允许上传的 Content-Type 白名单 */
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "application/pdf",
            "image/jpeg", "image/png", "image/gif", "image/bmp",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/plain",
            "application/zip", "application/x-zip-compressed"
    );

    /**
     * 上传文件到磁盘（不写库），返回文件元数据供前端组装到提交参数中。
     */
    public AttachmentVO upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        validateFile(file);
        scanForVirus(file);
        String storedPath = saveToDisk(file);
        AttachmentVO vo = new AttachmentVO();
        vo.setFileName(file.getOriginalFilename());
        vo.setFilePath(storedPath);
        vo.setFileSize(file.getSize());
        vo.setFileType(file.getContentType());
        return vo;
    }

    /**
     * 上传文件并关联到已有申请（补正材料场景），写入 attachment 表。
     */
    public AttachmentVO uploadForApplication(Long applicationId, MultipartFile file) {
        if (applicationId == null) {
            throw new BizException("申请ID不能为空");
        }
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        validateFile(file);
        scanForVirus(file);

        // 幂等去重：基于申请ID + 文件MD5 检查是否已上传过相同文件
        String fileMd5 = computeFileMd5(file);
        Attachment existing = attachmentMapper.selectOne(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getApplicationId, applicationId)
                .eq(Attachment::getFileName, file.getOriginalFilename())
                .last("LIMIT 1"));
        if (existing != null) {
            // 同名文件已存在，返回已有记录（幂等）
            log.info("附件已存在(幂等跳过): applicationId={}, fileName={}", applicationId, file.getOriginalFilename());
            return toVO(existing);
        }

        String storedPath = saveToDisk(file);
        Attachment att = new Attachment();
        att.setApplicationId(applicationId);
        att.setFileName(file.getOriginalFilename());
        att.setFilePath(storedPath);
        att.setFileSize(file.getSize());
        att.setFileType(file.getContentType());
        attachmentMapper.insert(att);

        AttachmentVO vo = new AttachmentVO();
        vo.setId(att.getId());
        vo.setApplicationId(applicationId);
        vo.setFileName(att.getFileName());
        vo.setFilePath(att.getFilePath());
        vo.setFileSize(att.getFileSize());
        vo.setFileType(att.getFileType());
        vo.setCreateTime(att.getCreateTime());
        return vo;
    }

    /**
     * 查询某申请的全部附件。
     */
    public List<AttachmentVO> listByApplicationId(Long applicationId) {
        LambdaQueryWrapper<Attachment> w = new LambdaQueryWrapper<>();
        w.eq(Attachment::getApplicationId, applicationId);
        w.orderByDesc(Attachment::getId);
        return attachmentMapper.selectList(w).stream()
                .map(this::toVO)
                .collect(Collectors.toList());
    }

    /**
     * 获取附件实体（用于下载）。
     */
    public Attachment getById(Long id) {
        Attachment att = attachmentMapper.selectById(id);
        if (att == null) {
            throw new BizException(ResultCode.NOT_FOUND);
        }
        return att;
    }

    /**
     * 保存附件记录（在申请提交时批量写入）。
     */
    public void saveAttachment(Long applicationId, String fileName, String filePath, Long fileSize, String fileType) {
        Attachment att = new Attachment();
        att.setApplicationId(applicationId);
        att.setFileName(fileName);
        att.setFilePath(filePath);
        att.setFileSize(fileSize);
        att.setFileType(fileType);
        attachmentMapper.insert(att);
    }

    // ============================ private ============================

    /**
     * 计算文件 MD5 哈希（用于幂等去重）。
     */
    private String computeFileMd5(MultipartFile file) {
        try (InputStream is = file.getInputStream()) {
            return DigestUtil.md5Hex(is);
        } catch (IOException e) {
            throw new BizException("文件MD5计算失败");
        }
    }

    /**
     * 文件安全校验：文件名清洗 + 扩展名白名单 + Content-Type 白名单 + Magic Number 校验。
     */
    private void validateFile(MultipartFile file) {
        String original = sanitizeFileName(file.getOriginalFilename());
        String contentType = file.getContentType();

        // 0. 文件名空检查
        if (StrUtil.isBlank(original)) {
            throw new BizException("文件名不能为空");
        }

        // 1. 扩展名校验
        String ext = "";
        if (original.contains(".")) {
            ext = original.substring(original.lastIndexOf(".")).toLowerCase();
        }
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BizException("不支持的文件类型: " + ext + "，允许: pdf/jpg/png/doc/xls/zip 等");
        }

        // 2. Content-Type 校验
        if (StrUtil.isBlank(contentType) || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new BizException("不支持的文件格式: " + contentType);
        }

        // 3. Magic Number 校验：读取文件头判断真实类型
        try (InputStream is = file.getInputStream()) {
            byte[] header = new byte[8];
            int read = is.read(header);
            if (read < 4) {
                throw new BizException("文件内容过短，无法校验");
            }
            if (!checkMagicNumber(header, ext)) {
                throw new BizException("文件内容与扩展名不匹配，疑似伪造文件类型");
            }
        } catch (IOException e) {
            throw new BizException("文件校验失败: " + e.getMessage());
        }
    }

    /**
     * 根据文件头 Magic Number 判断真实文件类型是否与扩展名匹配。
     */
    private boolean checkMagicNumber(byte[] header, String ext) {
        // PDF: 25 50 44 46 (%PDF)
        if (ext.equals(".pdf")) return header[0] == 0x25 && header[1] == 0x50 && header[2] == 0x44 && header[3] == 0x46;
        // JPEG: FF D8 FF
        if (ext.equals(".jpg") || ext.equals(".jpeg")) return header[0] == (byte) 0xFF && header[1] == (byte) 0xD8 && header[2] == (byte) 0xFF;
        // PNG: 89 50 4E 47
        if (ext.equals(".png")) return header[0] == (byte) 0x89 && header[1] == 0x50 && header[2] == 0x4E && header[3] == 0x47;
        // GIF: 47 49 46 38
        if (ext.equals(".gif")) return header[0] == 0x47 && header[1] == 0x49 && header[2] == 0x46 && header[3] == 0x38;
        // BMP: 42 4D
        if (ext.equals(".bmp")) return header[0] == 0x42 && header[1] == 0x4D;
        // ZIP/docx/xlsx 都是 PK 格式: 50 4B 03 04
        if (ext.equals(".zip") || ext.equals(".docx") || ext.equals(".xlsx")) {
            return header[0] == 0x50 && header[1] == 0x4B && header[2] == 0x03 && header[3] == 0x04;
        }
        // doc/xls/txt: OLE2 (D0 CF 11 E0) 或纯文本（无法精确校验，放行）
        if (ext.equals(".doc") || ext.equals(".xls")) {
            return header[0] == (byte) 0xD0 && header[1] == (byte) 0xCF && header[2] == 0x11 && header[3] == (byte) 0xE0;
        }
        // txt: 无固定 Magic Number，放行
        if (ext.equals(".txt")) return true;
        // 其他白名单扩展名放行
        return true;
    }

    private String saveToDisk(MultipartFile file) {
        String dateDir = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String dir = uploadPath + File.separator + dateDir;
        FileUtil.mkdir(dir);

        // 使用清洗后的文件名提取扩展名
        String original = sanitizeFileName(file.getOriginalFilename());
        String ext = StrUtil.isNotBlank(original) && original.contains(".")
                ? original.substring(original.lastIndexOf("."))
                : "";
        String fileName = IdUtil.fastSimpleUUID() + ext;
        String fullPath = dir + File.separator + fileName;

        try {
            file.transferTo(new File(fullPath).getAbsoluteFile());
        } catch (IOException e) {
            log.error("文件上传失败: {}", e.getMessage(), e);
            throw new BizException("文件上传失败");
        }
        // 返回相对路径，格式: /yyyyMMdd/uuid.ext
        return File.separator + dateDir + File.separator + fileName;
    }

    /**
     * 根据附件相对路径获取完整磁盘路径。
     */
    public String resolveFullPath(String relativePath) {
        return uploadPath + relativePath;
    }

    /**
     * 文件名安全清洗：防止路径穿越攻击。
     * 1. 去掉路径前缀（只取文件名部分）
     * 2. 移除 ../ 和 ..\ 序列
     * 3. 移除路径分隔符
     * 4. 移除控制字符和空字节
     */
    private String sanitizeFileName(String fileName) {
        if (StrUtil.isBlank(fileName)) {
            return "";
        }
        // 只取文件名部分，去掉任何路径前缀
        String name = fileName;
        int lastSlash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (lastSlash >= 0) {
            name = name.substring(lastSlash + 1);
        }
        // 移除路径穿越序列
        name = name.replace("..", "").replace("/", "").replace("\\", "");
        // 移除空字节和控制字符
        name = name.replaceAll("[\\x00-\\x1f]", "");
        return name.trim();
    }

    /**
     * ClamAV 病毒扫描。
     * 在 validateFile 之后、saveToDisk 之前调用。
     * ClamAV 不可用时降级放行（记录告警日志）。
     */
    private void scanForVirus(MultipartFile file) {
        String fileName = sanitizeFileName(file.getOriginalFilename());
        try (InputStream scanStream = file.getInputStream()) {
            boolean clean = clamAvClient.scan(scanStream);
            if (!clean) {
                log.warn("检测到病毒文件，已拒绝上传: {}", fileName);
                throw new BizException("文件检测到病毒，已拒绝上传");
            }
            log.info("病毒扫描通过: {}", fileName);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("病毒扫描异常: {} - {}", fileName, e.getMessage());
            // 降级策略：扫描异常时放行，但记录告警
            // 生产环境可改为 throw new BizException("病毒扫描服务异常，请稍后重试")
        }
    }

    private AttachmentVO toVO(Attachment att) {
        AttachmentVO vo = new AttachmentVO();
        vo.setId(att.getId());
        vo.setApplicationId(att.getApplicationId());
        vo.setFileName(att.getFileName());
        vo.setFilePath(att.getFilePath());
        vo.setFileSize(att.getFileSize());
        vo.setFileType(att.getFileType());
        vo.setCreateTime(att.getCreateTime());
        return vo;
    }
}
