package com.gov.application.service;

import com.gov.common.api.dto.ItemChangeEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

/**
 * 消费 item.change 事件，清除本地 Caffeine 缓存中的事项信息。
 * 解决跨服务缓存失效问题：item-service 修改事项后，application-service 的本地缓存能及时清除。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ItemCacheEvictConsumer {

    private final CacheManager cacheManager;

    @RabbitListener(queues = "#{itemChangeQueue.name}")
    public void handleItemChange(ItemChangeEvent event) {
        log.info("收到事项变更通知: itemId={}, action={}, 清除本地缓存", event.getItemId(), event.getAction());
        Cache cache = cacheManager.getCache("itemCache");
        if (cache != null) {
            cache.evict(event.getItemId());
            log.info("Caffeine 缓存已清除: itemCache::{}", event.getItemId());
        }
    }
}
