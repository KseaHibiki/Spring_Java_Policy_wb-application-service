# application-service - 申请服务

> 政务服务一网通办模拟平台 · 核心业务模块

## 模块定位

代码量最大的微服务（1149 行），承载核心业务：群众提交政务申请、附件上传、申请查询与撤回。包含分布式锁、MQ 事务一致性、ClamAV 病毒扫描等多重安全保障。

## 核心文件

| 文件 | 行数 | 职责 |
|------|------|------|
| `service/ApplicationFormService.java` | 258 | 申请提交核心：分布式锁+缓存+MQ 事务一致性+乐观锁撤回 |
| `service/AttachmentService.java` | 307 | 文件上传 6 层安全链：大小/文件名/扩展名/Content-Type/Magic Number/ClamAV |
| `config/ClamAvClient.java` | 95 | 纯 JDK Socket 调 ClamAV clamd，零第三方依赖 |
| `service/ItemCacheEvictConsumer.java` | 27 | MQ 消费者：事项更新后主动失效本地缓存 |
| `config/RabbitMqConfig.java` | 63 | 消息确认机制 + 死信队列 |
| `config/CacheConfig.java` | 27 | Caffeine 本地缓存配置 |
| `feign/ItemFeignClient.java` | 18 | Feign 跨服务调用事项服务 |
| `feign/ItemFeignClientFallback.java` | 21 | 断路器降级，服务不可用时返回默认值 |

## 核心设计

### 1. 申请提交 4 层并发安全保护

```
submit(dto) 进入
  │
  ├─ 第0层：Redisson 分布式锁（幂等防重）
  │    key = "gov:idempotent:submit:{userId}:{itemId}"
  │    tryLock(0, 10s) → 获取不到立即抛 409 "请勿重复提交"
  │
  ├─ 第1层：事项校验 + Caffeine 本地缓存
  │    @Cacheable("itemCache") → 先查本地缓存，没有才 Feign 调用
  │
  ├─ 第2层：DB 写入（@Transactional 事务）
  │    INSERT application_form (status=1 审核中)
  │    INSERT attachments（批量）
  │
  └─ 第3层：事务提交后才发 MQ（关键！）
       TransactionSynchronizationManager.registerSynchronization({
           afterCommit() → rabbitTemplate.send("application.submitted", event)
       })
       → 保证 DB 一定写成功后才通知审批服务
```

### 2. 文件上传 6 层安全链

```
用户上传文件
  ├─ P0: 文件大小限制 (≤20MB, yml 配置)
  ├─ P1: 文件名清洗 (sanitizeFileName → 去除 ../ 和路径分隔符)
  ├─ 扩展名白名单 (.pdf/.jpg/.png/.doc/.xls/.zip 等)
  ├─ Content-Type 白名单
  ├─ Magic Number 校验 (防 exe 伪装 pdf)
  └─ P2: ClamAV 病毒扫描 (clamd INSTREAM → "stream: OK")
```

### 3. 乐观锁撤回

```java
// 先查出当前 version
Integer version = form.getVersion();
// 更新时带 version 条件
UPDATE application_form SET status=4, version=version+1
WHERE id=? AND version=version
// affected rows = 0? → 被别人改过 → 抛 409 "请刷新后重试"
```

## 状态机

```
0 待提交 ──提交──→ 1 审核中 ──通过──→ 2 已通过
                       │
                       └──驳回──→ 3 已驳回

0 待提交 ──撤回──→ 4 已撤回
1 审核中 ──撤回──→ 4 已撤回
```

## MQ 事件

| 事件 | 路由键 | 消费者 | 用途 |
|------|--------|--------|------|
| application.submitted | gov.topic | approval-service | 通知审批服务缓存待办 |
| application.submitted | gov.topic | notification-service | 通知申请人"申请已受理" |
| item.change | gov.topic | ItemCacheEvictConsumer | 事项更新后失效本地缓存 |

## 依赖关系

- 依赖 `common`（UserContext、Result、JwtUtil）
- 依赖 `common-web`（SecurityConfig、JwtHeaderAuthenticationFilter）
- 通过 Feign 调用 `item-service`
- 通过 MQ 通知 `approval-service` 和 `notification-service`

## 技术栈

- Spring Boot 3.x + Spring Cloud
- MyBatis-Plus（ORM + 乐观锁）
- Redisson（分布式锁）
- Caffeine（本地缓存）
- RabbitMQ（消息队列 + 事务一致性）
- Flyway（数据库版本迁移）
- ClamAV（病毒扫描）
