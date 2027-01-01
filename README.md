# zchat 后端（Spring Boot）

微信风格的即时通讯服务端，配套 [zchat 前端](https://github.com/dream-alphabet/zchat-front) 使用。

## 项目简介

基于 Spring Boot 的 IM 服务端，提供完整的聊天能力：

- **用户体系**：邮箱注册/登录（图形验证码）、Token 鉴权（Redis 会话，7 天过期）、头像/昵称/个性签名
- **消息系统**：单聊/群聊消息收发、WebSocket 实时推送、消息分页/搜索定位、撤回/多选转发/合并转发（聊天记录快照）
- **社交关系**：好友申请/验证、备注、拉黑、仅聊天、群聊（创建/解散/公告/二维码/群成员）
- **朋友圈**：图文发布、点赞评论、背景图、个人主页
- **音视频通话**：WebRTC 信令服务（配合 Coturn TURN 服务器）
- **AI 机器人**：内置机器人助手，支持多模态（文字/图片），带会话记忆与限流
- **文件存储**：本地磁盘存储（头像/图片/视频/语音/文件），hash 去重
- **可观测性**：Prometheus 指标（接口/消息监控）、Knife4j 接口文档

## 技术栈

| 分类 | 技术 |
|------|------|
| 语言/框架 | Java 17、Spring Boot 3.2.7 |
| ORM | MyBatis-Plus 3.5.9（含全文索引 ngram 检索） |
| 存储 | MySQL 8、Redis 6 |
| 连接池 | Druid |
| AI | Spring AI（OpenAI 兼容接口，默认小米 MiMo mimo-v2.5） |
| 实时通信 | WebSocket（原生 + 自定义协议） |
| 通话 | WebRTC 信令（配合 Coturn） |
| 文档/监控 | Knife4j（OpenAPI 3）、Spring Actuator + Prometheus |
| 其他 | wf-captcha（图形验证码）、Lombok |

## 环境要求

- JDK 17+、Maven 3.6+
- MySQL 8（需开启 utf8mb4）
- Redis 6+
- （可选）AI 接口 Key：小米 MiMo 或其他 OpenAI 兼容服务

## Quick Start

```bash
# 1. 初始化数据库（建库建表）
#    执行 部署/init.sql；或使用 docker 启动依赖（空数据卷会自动导入 init.sql）：
#    cd 部署 && docker compose up -d mysql redis

# 2. 配置环境变量（application-dev.yml 从环境变量读取凭据，缺失会启动失败）
#    需要：DB_USERNAME、DB_PASSWORD、REDIS_PASSWORD、MIMO_API_KEY
#    数据库/Redis 地址默认连 application-dev.yml 中的 192.168.200.130，可在该文件调整
#    DB_USERNAME 使用应用账号（部署 Compose 默认 zchat，不要再用 root）
#    Windows:   set DB_USERNAME=zchat && set DB_PASSWORD=your_app_pwd && set REDIS_PASSWORD=your_pwd
#    Linux/mac: export DB_USERNAME=zchat DB_PASSWORD=your_app_pwd REDIS_PASSWORD=your_pwd

# 3. 配置 AI Key（环境变量方式，不硬编码）
#    Windows:   set MIMO_API_KEY=your_key
#    Linux/mac: export MIMO_API_KEY=your_key

# 4. 启动
mvn spring-boot:run
```

启动后：

- HTTP 服务：`http://localhost:8080`（Controller 路径不带 `/api`；经 nginx 代理访问才是 `/api` 前缀）
- WebSocket：`ws://localhost:8081/ws?token=登录token`（实时消息推送）
- 接口文档：`http://localhost:8080/doc.html`（Knife4j）

## 主要配置

| 配置项 | 说明 | 位置 |
|--------|------|------|
| `app.web-port` / `app.ws-port` | HTTP 端口 8080 / WebSocket 端口 8081 | application.yml |
| `app.file-folder` | 文件存储目录 | application-dev.yml |
| `ai.base-url` / `ai.model` | AI 接口地址与模型（默认 mimo-v2.5） | application-dev.yml |
| `spring.ai.robot.rate-limit` | 机器人限流（10 条/分钟） | application.yml |
| `ROBOT_AI_MAX_LENGTH` | 机器人回复最大长度（2000 字） | Constants.java |

> AI 接口为 OpenAI 兼容协议，替换其他模型时注意调整 `application.yml` 中的 `max-tokens`、`thinking`（深度思考）等参数，并确认模型支持 `max_tokens` 字段。

## 部署（可选）

`部署/` 目录提供了完整的部署编排：

- **docker-compose.yml**：MySQL、Redis、Coturn（TURN 服务器）、nginx
- **nginx.conf**：静态文件服务 + API 反向代理
- **prometheus.yml / Grafana**：监控采集与看板
- **turnserver.conf**：WebRTC 通话中继（**需公网可访问的 IP/域名**，局域网内不可用）

启动前必须准备 nginx 的 TLS 证书和私钥（仓库只带 `certs/zchat.crt`，私钥不入库）：

```bash
# 在 backend 目录先构建后端起容器需要的 jar
mvn -DskipTests package
cd 部署
# 已有生产证书时跳过这一步；首次生成自签证书必须同步替换前端内置 CA 并重新打包客户端
sh init-certs.sh --force "IP:192.168.1.10,DNS:zchat.local"
docker compose up -d
```

未提供 `certs/zchat.key` 时 nginx 会启动失败，`init-certs.sh` 会在启动前生成自签证书或给出明确提示。

已有数据卷升级时，MySQL 不会因 `MYSQL_USER` 变化自动补建应用账号，需要先重启 mysql 再执行一次幂等脚本（读取 `.env`）：

```bash
docker compose up -d mysql
sh ensure-mysql-app-user.sh
```

如果是从旧版本升级，按需执行 `部署/` 下的迁移脚本：`migrate_group_status_default.sql`、`migrate_chat_record_file.sql`、`migrate_chat_session_clear_time.sql`、`migrate_group_name_reuse.sql`、`migrate_chat_message_client_msg_id.sql`、`migrate_performance_indexes.sql`。

## 测试

```bash
mvn test
# 真实 MySQL Mapper 集成测试（默认跳过），连接已有 MySQL 并自动回滚测试数据
ZCHAT_MYSQL_TEST_URL="jdbc:mysql://localhost:3306/zchat?useSSL=false&allowPublicKeyRetrieval=true" \
ZCHAT_MYSQL_TEST_USER=root ZCHAT_MYSQL_TEST_PASSWORD=your_pwd mvn test
```

CI 或本地可用 `部署/docker-compose.yml` 里的 MySQL 设置上述环境变量，让文件鉴权、朋友圈可见性等 SQL 在真实数据库上验证。

## 注意事项

- **消息内容上限 2000 字**（`chat_message.message_content` / `chat_session.last_message` 为 `varchar(2000)`），AI 回复超长会自动截断；MySQL 严格模式下插入超长字符串会报错。
- **WebSocket 鉴权**：连接时通过 `?token=` 校验登录态，token 存 Redis，7 天过期。
- **文件存储**：当前为本地磁盘目录，生产环境建议替换为对象存储（改造 `FileTools`/文件上传接口）。
- **开发环境/部署**：数据库/Redis/TURN 凭据均通过环境变量注入（`.env`），nginx 默认 80 跳 443 HTTPS；自签证书放在 `部署/certs/`，换 IP/域名需重新签发并同步前端内置 CA。
- **数据库**：应用使用仅授权 `zchat` 库的专用账号连接（部署 Compose 默认 `zchat`），不要用 root。
- **接口文档**：Knife4j 默认开启，生产环境建议按需关闭。
