package com.gov.application.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * ClamAV 病毒扫描客户端。
 * 通过 TCP socket 调用 clamd 的 INSTREAM 命令扫描文件流。
 * 无需第三方依赖，纯 JDK socket 实现。
 */
@Slf4j
@Component
public class ClamAvClient {

    @Value("${clamav.host:localhost}")
    private String host;

    @Value("${clamav.port:3310}")
    private int port;

    @Value("${clamav.enabled:true}")
    private boolean enabled;

    @Value("${clamav.timeout:30000}")
    private int timeout;

    /**
     * 扫描输入流中的文件内容。
     *
     * @param inputStream 文件输入流
     * @return true=安全，false=检测到病毒
     */
    public boolean scan(InputStream inputStream) {
        if (!enabled) {
            log.debug("ClamAV 扫描已禁用，跳过扫描");
            return true;
        }

        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeout);
            socket.setSoTimeout(timeout);

            OutputStream out = socket.getOutputStream();
            // 发送 INSTREAM 命令（带 z 前缀表示以 null 结尾）
            out.write("zINSTREAM\0".getBytes(StandardCharsets.UTF_8));
            out.flush();

            // 分块发送文件内容
            byte[] buffer = new byte[2048];
            int read;
            while ((read = inputStream.read(buffer)) > 0) {
                // 每块前缀：4 字节大端序长度
                byte[] lengthBytes = ByteBuffer.allocate(4).putInt(read).array();
                out.write(lengthBytes);
                out.write(buffer, 0, read);
            }
            // 发送 0 长度表示流结束
            out.write(ByteBuffer.allocate(4).putInt(0).array());
            out.flush();

            // 读取 clamd 响应
            byte[] responseBytes = new byte[256];
            int responseLen = socket.getInputStream().read(responseBytes);
            String response = new String(responseBytes, 0, responseLen, StandardCharsets.UTF_8).trim();

            log.info("ClamAV 扫描结果: {}", response);

            // "stream: OK" = 安全，"stream: Virus FOUND" = 感染
            return response.contains("OK") && !response.contains("FOUND");

        } catch (Exception e) {
            log.error("ClamAV 扫描异常，降级策略：放行但记录告警 - {}", e.getMessage());
            // 降级策略：ClamAV 不可用时放行文件，但记录告警日志
            // 生产环境可改为 throw new BizException("病毒扫描服务不可用") 拒绝上传
            return true;
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Exception e) {
                    log.warn("关闭 ClamAV socket 异常: {}", e.getMessage());
                }
            }
        }
    }

    /**
     * 检查 ClamAV 服务是否可用。
     */
    public boolean isAvailable() {
        if (!enabled) {
            return false;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 3000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
