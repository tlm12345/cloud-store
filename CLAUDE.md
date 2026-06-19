# CLAUDE.md

本文件为 Claude Code (claude.ai/code) 在此仓库中工作时提供指导。

## 项目概述

奇文网盘 — 分布式文件存储系统。本项目为 Spring Boot 后端，前端为 Vue CLI@3 项目 [qiwen-file-web](https://gitee.com/qiwen-cloud/qiwen-file-web)。支持本地磁盘、阿里云 OSS、FastDFS、MinIO、七牛云 KODO 等多种存储后端。

## 构建与运行

```bash
# 构建（默认跳过测试）
mvn clean install -s src/main/resources/build/settings.xml

# 以 dev 环境运行
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 运行单个测试
mvn test -Dtest=ClassName -DfailIfNoTests=false -DskipTests=false
```

主类：`com.qiwenshare.file.FileApplication`，默认端口 8080。
运行环境依赖：JDK 8、MySQL（数据库名 `file`）、Redis。Elasticsearch 为可选依赖，用于文件搜索功能。

## 关键依赖

本项目依赖 Gitee 组织 `qiwen-cloud` 下的两个兄弟仓库：

- **qiwen-common**（`com.qiwenshare:qiwen-common`）— 公共工具类、异常定义、基础类
- **ufop-spring-boot-starter** — 统一文件操作平台（UFOP），抽象了不同存储后端的读写操作

父 POM 为 `com.qiwenshare:qiwenshare:1.2.8`。依赖版本号在父 POM 中统一管理，本项目 POM 中不指定版本号。

## 项目架构

### 分层结构

```
controller  →  api (接口)  →  service (实现)  →  mapper (MyBatis) + JPA
     ↑                           ↑
   dto/vo                      domain (实体)
```

- **controller/** — 10 个 REST 控制器：`FileController`（文件操作）、`UserController`（用户）、`ShareController`（分享）、`FiletransferController`（上传下载）、`RecoveryFileController`（回收站）、`CommonFileController`（公共文件）、`NoticeController`（公告）、`OfficeController`（Office 在线编辑）、`SysParamController`（系统参数）、`TaskController`（上传任务）。
- **api/** — 服务接口，实现在 **service/** 中。
- **mapper/** — MyBatis-Plus 的 Mapper 接口（继承 `BaseMapper`），对应的 XML 映射文件在 `src/main/resources/mapper/*.xml`。
- **domain/** — JPA `@Entity` 实体类，同时作为 MyBatis 的结果映射，身兼两职。
- **dto/** — 请求体对象。**vo/** — 响应体对象。
- **component/** — 可注入的业务组件：`FileDealComp`（文件操作逻辑）、`JwtComp`（JWT 创建/解析）、`AsyncTaskComp`（异步任务）、`UserDealComp`（用户处理）。
- **office/** — OnlyOffice 集成层：文档服务器回调、管理器（callback/document/history/jwt/template）、模型、服务、序列化器。

### 认证与鉴权

基于 Spring Security 的无状态 JWT 认证（`config/security/`）。

**过滤器链：**
1. `JwtAuthenticationTokenFilter` — 从请求头提取 `token`，从 Redis 中加载用户信息，设置 `SecurityContext`
2. `UrlFilterInvocationSecurityMetadataSource` — 动态 URL 权限元数据源
3. `UrlAccessDecisionManager` — 运行时访问决策

公开接口在 `SecurityConfig.java` 和 `JwtAuthenticationTokenFilter.ignoreUri[]` 两处配置。**新增公开接口时两处都必须同步更新。**

JWT token 服务端存储在 Redis 中。Token 解析使用 `io.jsonwebtoken`，采用 AES 签名 HMAC。相关配置在 `application.properties` 中以 `jwt.*` 为前缀。

### 文件存储 (UFOP)

通过 `ufop.storage-type` 属性选择存储后端：
- `0` = 本地磁盘（路径：`ufop.local-storage-path`）
- 其他值对应阿里云 OSS、FastDFS、MinIO、七牛云 KODO

文件上传支持分片上传、MD5 秒传和断点续传。上传流程：`FiletransferController` → `FiletransferService` → UFOP 写入器。

### 双 ORM

JPA 负责数据库 DDL（`spring.jpa.hibernate.ddl-auto=update`），MyBatis-Plus 负责查询操作。命名策略使用 `PhysicalNamingStrategyStandardImpl`，即实体字段名与数据库列名直接映射，不做下划线转换。

### 数据库初始化

启动时，`JwtAuthenticationTokenFilter` 检查 `sys_param` 表中是否存在与 `qiwen.file.version`（来自配置文件）匹配的版本记录。如果不匹配，拒绝所有请求并提示执行 `src/main/resources/import.sql` 初始化脚本。

### OnlyOffice 集成

`office/` 包处理 OnlyOffice 文档服务器协议：
- 回调接口接收文档状态更新（编辑中、已保存、已关闭）
- 与文档服务器之间使用 JWT 安全通信
- 支持基于模板创建文档（Word、Excel、PowerPoint）

## 测试

测试框架使用 `spring-boot-starter-test` + JUnit。默认 Maven 构建跳过测试（`<skipTests>true</skipTests>`）。需要运行时通过 `-DskipTests=false` 开启。
