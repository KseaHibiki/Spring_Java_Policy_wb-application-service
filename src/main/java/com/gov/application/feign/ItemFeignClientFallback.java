package com.gov.application.feign;

import com.gov.common.api.dto.ItemDTO;
import com.gov.common.response.Result;
import com.gov.common.response.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * ItemFeignClient 降级处理。
 * <p>
 * 当 item-service 不可用时，返回空 Result 而非抛异常，
 * 业务层判断 data == null 后给出友好提示。
 */
@Slf4j
@Component
public class ItemFeignClientFallback implements ItemFeignClient {

    @Override
    public Result<ItemDTO> getItemDTO(Long id) {
        log.warn("item-service 不可用，触发降级: itemId={}", id);
        return Result.fail(ResultCode.SERVICE_UNAVAILABLE, "事项服务暂时不可用，请稍后重试");
    }
}
