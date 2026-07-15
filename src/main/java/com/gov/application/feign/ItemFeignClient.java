package com.gov.application.feign;

import com.gov.common.api.dto.ItemDTO;
import com.gov.common.response.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * 调用 item-service 获取事项信息（Feign 直连，绕过网关）。
 * 配置 Resilience4j 熔断降级，item-service 不可用时走 ItemFeignClientFallback。
 */
@FeignClient(name = "item-service", path = "/item/item-info", fallback = ItemFeignClientFallback.class)
public interface ItemFeignClient {

    /**
     * 获取事项 DTO（供申请时校验事项是否存在、是否已发布）。
     */
    @GetMapping("/{id}/dto")
    Result<ItemDTO> getItemDTO(@PathVariable("id") Long id);
}
