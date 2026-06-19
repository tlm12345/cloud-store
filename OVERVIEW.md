# 奇文网盘（Qiwen File）项目全面分析文档

> 本文档从系统设计角度全面分析奇文网盘后端项目，适用于新加入的开发者快速理解项目架构并进行二次开发。

---

## 目录

1. [项目概述](#1-项目概述)
2. [需求分析](#2-需求分析)
3. [用户用例](#3-用户用例)
4. [高层设计：系统架构](#4-高层设计系统架构)
5. [底层设计：模块详细设计](#5-底层设计模块详细设计)
6. [数据流图](#6-数据流图)
7. [数据库设计](#7-数据库设计)
8. [技术要点与二次开发指引](#8-技术要点与二次开发指引)

---

## 1. 项目概述

**奇文网盘**是一个基于 Spring Boot + Vue CLI@3 的**分布式文件存储管理系统**。本项目为其后端，主要负责文件元数据管理、存储抽象、用户权限、分享管理等核心业务逻辑。

### 技术栈

| 层次 | 技术 |
|------|------|
| 基础框架 | Spring Boot 2.x, JDK 8 |
| 微服务组件 | Spring Cloud Hoxton.SR1 |
| 数据库 | MySQL 8+ |
| ORM | JPA (DDL自动建表) + MyBatis-Plus (业务查询) |
| 缓存 | Redis |
| 搜索引擎 | Elasticsearch 8.1.2（可选，用于文件搜索） |
| 安全框架 | Spring Security + JWT 无状态认证 |
| 文件存储 | UFOP（统一文件操作平台，自研） |
| 在线文档 | OnlyOffice 集成 |
| API 文档 | SpringDoc OpenAPI |
| 构建工具 | Maven |

### 依赖关系

```
qiwen-file (本项目)
  ├── com.qiwenshare:qiwenshare (父POM，版本管理)
  ├── com.qiwenshare:qiwen-common (公共工具模块)
  └── com.qiwenshare:ufop-spring-boot-starter (文件存储抽象层)
```

---

## 2. 需求分析

### 2.1 功能需求

#### 模块一：用户管理
- **用户注册**：手机号 + 密码注册，密码使用 MD5(MD5(password) + salt) 哈希
- **用户登录**：手机号 + 密码登录，返回 JWT Token
- **Token 验证**：每次请求校验 Token 有效性，记录登录日志
- **用户角色**：超级管理员（roleId=1）、普通用户（roleId=2）

#### 模块二：文件管理
- **创建文件/文件夹**：支持创建在线文档（Word/Excel/PPT）和文件夹
- **上传文件**：支持分片上传、秒传（MD5 去重）、断点续传、拖拽上传、截图粘贴
- **下载文件**：单文件下载、批量下载（自动打包为 ZIP）
- **删除文件**：逻辑删除（标记 deleteFlag=1），移入回收站
- **移动/复制文件**：支持单文件/批量操作，含路径冲突检测
- **重命名文件**：文件夹重命名时递归更新子文件路径
- **文件搜索**：基于 Elasticsearch 的文件名模糊搜索，支持高亮
- **解压缩**：支持 ZIP/RAR 在线解压，三种解压模式
- **文件预览**：图片、视频（流媒体）、音频、PDF、文本等在线预览
- **文件详情**：查看文件元数据，音乐文件解析 MP3/FLAC 标签信息

#### 模块三：回收站
- **回收站列表**：查看已删除的文件
- **还原文件**：从回收站恢复到原路径或指定路径
- **彻底删除**：物理删除文件和元数据

#### 模块四：文件分享
- **创建分享**：支持公共分享（无需提取码）和私密分享（需提取码）
- **设置有效期**：分享链接可设置过期时间
- **提取码验证**：验证提取码正确性
- **过期检查**：验证分享链接是否过期
- **保存到网盘**：将他人分享的文件保存到自己的网盘

#### 模块五：Office 在线编辑
- **在线预览**：通过 OnlyOffice 实现在线预览 Office 文档
- **在线编辑**：支持 Word、Excel、PPT 的在线编辑
- **回调保存**：文档编辑完成后通过回调接口保存文件

#### 模块六：系统管理
- **系统参数**：查询系统配置（如存储总容量）
- **公告管理**：系统公告的查询和展示
- **存储容量**：实时显示用户已用/总存储空间

### 2.2 非功能需求

- **安全性**：JWT 无状态认证 + 动态 URL 权限控制
- **可扩展存储**：通过 UFOP 抽象层支持本地、阿里云 OSS、FastDFS、MinIO、七牛云等多种存储后端
- **高性能上传**：分片上传 + 秒传（MD5 去重）+ 断点续传
- **并发处理**：自定义线程池处理异步任务（ES 同步、文件解压等）

---

## 3. 用户用例

### 用例图（文字描述）

```
用户
├── 注册账号
├── 登录系统
├── 文件操作
│   ├── 上传文件（单文件/批量/文件夹/拖拽/粘贴截图）
│   ├── 下载文件（单文件/批量打包下载）
│   ├── 创建文件夹
│   ├── 创建在线文档（Word/Excel/PPT）
│   ├── 删除文件（移入回收站）
│   ├── 移动文件
│   ├── 复制文件
│   ├── 重命名文件
│   ├── 搜索文件
│   ├── 解压文件
│   ├── 预览文件（图片/视频/音频/文本/Office）
│   ├── 在线编辑（Markdown/代码/Office文档）
│   └── 查看文件详情
├── 回收站操作
│   ├── 查看回收站列表
│   ├── 还原文件
│   └── 彻底删除
├── 分享操作
│   ├── 创建分享链接（含提取码/有效期）
│   ├── 查看已分享列表
│   ├── 查看他人分享
│   ├── 输入提取码访问
│   └── 保存分享文件到自己的网盘
└── 系统功能
    ├── 查看存储空间
    └── 查看系统公告
```

### 核心用例流程

**用例1：上传文件（含秒传）**

```
用户发起上传 → [GET] /filetransfer/uploadfile?identifier=MD5
  ├── 查询 file 表：MD5 是否已存在？
  │   ├── 是 → 秒传：直接创建 userfile 记录，返回 skipUpload=true
  │   └── 否 → 返回 skipUpload=false + 已上传分片列表
  └── 用户发起实际上传 → [POST] /filetransfer/uploadfile
        ├── 分片未完成 → 记录 uploadtask_detail，返回继续上传
        └── 分片完成 → UFOP 写入文件 → 创建 file 记录 → 创建 userfile 记录
```

**用例2：文件分享与访问**

```
分享者：POST /share/sharefile {userFileIds, endTime, shareType}
  → 创建 share 记录（生成 shareBatchNum）
  → 创建 shareFile 记录（关联分享的文件）
  → 返回 shareBatchNum + extractionCode

访问者：
  1. GET /share/sharetype?shareBatchNum=xxx → 判断是否需要提取码
  2. GET /share/checkendtime?shareBatchNum=xxx → 判断是否过期
  3. 如需提取码：GET /share/checkextractioncode → 验证提取码
  4. GET /share/sharefileList → 查看分享文件列表
  5. POST /share/savesharefile → 保存到自己的网盘
```

---

## 4. 高层设计：系统架构

### 4.1 分层架构图

```
┌─────────────────────────────────────────────────────────┐
│                    前端 (Vue CLI@3)                      │
│              qiwen-file-web (独立项目)                   │
└────────────────────┬────────────────────────────────────┘
                     │ HTTP/REST API
┌────────────────────▼────────────────────────────────────┐
│                  Controller 层 (10个)                     │
│  File / User / Share / Filetransfer / RecoveryFile      │
│  CommonFile / Notice / Office / SysParam / Task         │
│  职责：接收请求、参数校验、调用Service、返回RestResult    │
└────────────────────┬────────────────────────────────────┘
                     │
┌────────────────────▼────────────────────────────────────┐
│                   API 接口层 (16个)                       │
│  定义服务契约，与 Service 一一对应                        │
└────────────────────┬────────────────────────────────────┘
                     │
┌────────────────────▼────────────────────────────────────┐
│                  Service 实现层 (16个)                    │
│  核心业务逻辑，继承 MyBatis-Plus ServiceImpl              │
│  使用 @Transactional 管理事务                            │
└────────────────────┬────────────────────────────────────┘
                     │
         ┌───────────┼───────────┐
         ▼           ▼           ▼
┌──────────┐ ┌──────────┐ ┌──────────┐
│  Mapper  │ │   JPA    │ │  UFOP    │
│(MyBatis) │ │Repository│ │ Factory  │
│ 19个接口 │ │(DDL建表) │ │存储抽象层 │
└────┬─────┘ └──────────┘ └────┬─────┘
     │                         │
     ▼                         ▼
┌──────────┐          ┌────────────────┐
│  MySQL   │          │  文件存储后端    │
│          │          │ Local/OSS/     │
│          │          │ FastDFS/MinIO/ │
│          │          │ KODO           │
└──────────┘          └────────────────┘
     ▲
┌────┴─────┐     ┌──────────┐
│  Redis   │     │Elasticsearch│
│(Token/   │     │ (文件搜索)  │
│ Session) │     └──────────┘
└──────────┘
```

### 4.2 核心设计决策

**决策1：双 ORM 策略（JPA + MyBatis-Plus）**

- **JPA**：只负责 DDL 自动建表/更新表结构（`ddl-auto=update`），不用于业务查询
- **MyBatis-Plus**：负责所有业务查询操作，Mapper 接口继承 `BaseMapper`，复杂查询通过 XML 映射文件
- **原因**：利用 JPA 的自动建表简化部署，利用 MyBatis-Plus 的灵活性和性能处理复杂查询

**决策2：物理文件与逻辑文件分离**

- **file 表**：存储物理文件信息（fileUrl, fileSize, identifier/MD5, storageType）
- **userfile 表**：存储用户文件关系（fileName, filePath, userId, fileId）
- **优势**：同一物理文件可被多个用户引用（秒传、复制场景），修改时 COW（Copy-on-Write）

**决策3：UFOP 存储抽象层**

- 通过 `ufop.storage-type` 配置切换存储后端
- Factory 模式：`UFOPFactory` 根据 storageType 获取对应的 Uploader/Downloader/Deleter/Copier/Previewer/Writer/Reader
- 新增存储后端只需实现对应接口即可

**决策4：回收站采用逻辑删除 + 批次号**

- 删除操作设置 `deleteFlag=1` + 生成 `deleteBatchNum`
- 回收站（recoveryfile 表）记录删除批次
- 还原时按批次号批量恢复，支持路径冲突去重

### 4.3 安全架构

```
请求 → JwtAuthenticationTokenFilter (第1过滤器)
         ├── 白名单URL？ → 直接放行
         └── 需要认证 → 提取token → 解析JWT → 查Redis → 设置SecurityContext
              → UrlFilterInvocationSecurityMetadataSource (第2过滤器)
                   └── 获取URL所需权限 → UrlAccessDecisionManager 决策
                        ├── 有权限 → 放行
                        └── 无权限 → JwtAccessDeniedHandler 返回JSON错误
```

**重要**：公开接口白名单需在两处同步维护：
1. `SecurityConfig.java` 的 `.antMatchers(...).permitAll()`
2. `JwtAuthenticationTokenFilter.ignoreUri[]` 数组

---

## 5. 底层设计：模块详细设计

### 5.1 包结构说明

```
com.qiwenshare.file
├── FileApplication.java         # 启动类（启用定时任务、事务管理、MyBatis扫描）
├── advice/                      # 全局异常处理
├── aop/                         # AOP切面（操作日志）
├── api/                         # 服务接口（16个）
├── component/                   # 业务组件（非Service层逻辑）
│   ├── FileDealComp.java        # 文件操作核心逻辑（重名处理、ES同步、权限校验、音乐解析）
│   ├── JwtComp.java             # JWT创建/解析工具
│   ├── UserDealComp.java        # 用户处理（去重校验等）
│   └── AsyncTaskComp.java       # 异步任务（解压、删除）
├── config/                      # 配置类
│   ├── security/                # Spring Security配置
│   │   ├── SecurityConfig.java  # 主安全配置
│   │   ├── entrypoint/          # 认证入口点
│   │   ├── filter/              # 自定义过滤器
│   │   ├── handle/              # 访问拒绝处理器
│   │   └── manager/             # 访问决策管理器
│   ├── es/                      # Elasticsearch配置
│   ├── jwt/                     # JWT配置属性
│   ├── mybitisplus/             # MyBatis-Plus配置
│   ├── onlyoffice/              # OnlyOffice配置
│   ├── openapi/                 # API文档配置
│   └── threadpool/              # 异步线程池配置
├── constant/                    # 枚举常量
├── controller/                  # REST控制器（10个）
├── domain/                      # 实体类（JPA + MyBatis-Plus 共用）
├── dto/                         # 数据传输对象（入参）
├── io/                          # IO工具（QiwenFile 路径处理）
├── mapper/                      # MyBatis Mapper接口（19个）
├── office/                      # OnlyOffice集成模块
│   ├── documentserver/          # 文档服务器交互
│   │   ├── callbacks/           # 回调处理
│   │   ├── managers/            # 管理器（回调/文档/历史/JWT/模板）
│   │   ├── models/              # 数据模型
│   │   └── storage/             # 存储处理
│   ├── dto/                     # Office相关DTO
│   ├── entities/                # Office实体
│   ├── mappers/                 # Office Mapper
│   ├── repositories/            # Office Repository
│   └── services/                # Office服务（含FileConfigurer）
├── service/                     # 服务实现（16个）
├── util/                        # 工具类
└── vo/                          # 视图对象（出参）
```

### 5.2 核心实体关系

```
UserBean (user表)
  ├── userId (PK)
  ├── username, password, telephone, salt
  ├── available (是否启用)
  └── wxOpenId (微信登录)

Role (role表)
  └── roleId=1 超级管理员, roleId=2 普通用户

UserFile (userfile表) —— 核心表，"用户文件关系"
  ├── userFileId (PK)
  ├── userId → UserBean (外键)
  ├── fileId → FileBean (外键，文件或目录时为空)
  ├── fileName (文件名/文件夹名)
  ├── filePath (父路径，根路径为 "/")
  ├── extendName (扩展名，目录时为空)
  ├── isDir (0=文件, 1=目录)
  ├── deleteFlag (0=正常, 1=已删除)
  └── deleteBatchNum (删除批次号)

FileBean (file表) —— "物理文件"
  ├── fileId (PK)
  ├── fileUrl (存储路径，由UFOP管理)
  ├── fileSize (文件大小)
  ├── identifier (MD5值，用于秒传)
  ├── storageType (存储类型，0=本地)
  └── fileStatus (0=失效, 1=生效)

Share (share表) —— "分享批次"
  ├── shareId (PK)
  ├── shareBatchNum (分享批次号，UUID)
  ├── shareType (0=公共, 1=私密需提取码)
  ├── extractionCode (提取码)
  ├── endTime (过期时间)
  └── shareStatus (0=正常,1=失效,2=撤销)

ShareFile (sharefile表) —— "分享文件明细"
  ├── shareFileId (PK)
  ├── shareBatchNum → Share
  ├── userFileId → UserFile
  └── shareFilePath (分享内的相对路径)

RecoveryFile (recoveryfile表) —— "回收站"
  ├── recoveryFileId (PK)
  ├── userFileId → UserFile
  ├── deleteTime
  └── deleteBatchNum (删除批次号)

UploadTask / UploadTaskDetail —— "上传任务/分片"
  ├── identifier (文件MD5)
  ├── chunkNumber, totalChunks
  └── uploadStatus (UNCOMPLATE/SUCCESS/FAIL)

Music / Image —— "媒体元数据"
  ├── fileId → FileBean
  ├── Music: artist, album, title, trackLength, lyrics, albumImage(Base64)
  └── Image: imageWidth, imageHeight
```

### 5.3 关键业务逻辑

#### 5.3.1 文件上传流程（FiletransferService）

```
uploadFileSpeed (GET) —— 秒传检测
  1. 根据 identifier (MD5) 查 file 表
  2. 存在 → 跳过上传，直接创建 userfile 记录（秒传）
  3. 不存在 → 返回 skipUpload=false + 已上传分片编号

uploadFile (POST) —— 实际上传
  1. 通过 UFOPFactory.getUploader() 获取对应存储的上传器
  2. uploader.upload() 保存文件到存储后端
  3. 成功 → 创建 file 记录 + userfile 记录
  4. 图片文件额外记录 Image 表（宽高）
  5. 音频文件异步解析元数据（parseMusicFile）
  6. 异步同步到 Elasticsearch
  7. 未完成 → 记录 uploadtask_detail（断点续传）
```

#### 5.3.2 文件删除/回收站流程

```
删除文件：
  1. userfile 表：set deleteFlag=1, deleteBatchNum=UUID
  2. recoveryfile 表：插入删除记录
  3. ES：异步删除索引

还原文件（RecoveryFileService.restorefile）：
  1. 按 deleteBatchNum 查所有待还原文件
  2. 检查原路径是否有重名 → getRepeatFileName 自动重命名
  3. 还原目录时递归恢复父目录（restoreParentFilePath）
  4. 更新 userfile: set deleteFlag=0
  5. 删除 recoveryfile 记录

彻底删除：
  1. 查 file 的引用计数（getFilePointCount）
  2. 引用数为1 → UFOP 物理删除文件 + 删除 file 记录
  3. 递归删除子目录文件和 userfile 记录
  4. 删除 recoveryfile 记录
```

#### 5.3.3 文件分享流程

```
创建分享（ShareController.shareFile）：
  1. 生成 shareBatchNum (UUID)
  2. shareType=1 → 生成6位随机数字 extractionCode
  3. 创建 share 记录
  4. 遍历 userFileIds：
     - 如果是目录 → 递归获取所有子文件，记录在 shareFile 中
     - 如果是文件 → 记录 shareFilePath="/"
  5. 返回 shareBatchNum + extractionCode

查看分享：
  1. sharetype → 返回 shareType（决定是否显示提取码输入框）
  2. checkendtime → 验证是否过期
  3. checkextractioncode → 验证提取码
  4. sharefileList → 分页展示分享目录下的文件

保存分享：
  1. 将分享文件复制到当前用户的网盘目录
  2. 目录递归处理，保持目录结构
  3. 重名自动处理
```

### 5.4 工具类：QiwenFile

`QiwenFile` 是文件路径处理的核心工具类，模拟文件系统路径操作：

```
new QiwenFile(filePath, fileName, isDirectory)
  ↓
路径格式化 formatPath():
  - 确保以 "/" 开头
  - 确保不以 "/" 结尾
  - 根路径="/" 特殊处理

核心方法：
  getPath()    → "/parent/child/file.txt"  (完整路径)
  getParent()  → "/parent/child"           (父路径)
  getName()    → "file.txt"                (文件名+扩展名)
  getExtendName() → "txt"                  (扩展名)
  getNameNotExtend() → "file"             (无扩展名文件名)
```

---

## 6. 数据流图

### 6.1 顶层数据流图

```
                    ┌──────────────┐
                    │    用户       │
                    └──────┬───────┘
                           │
            ┌──────────────┼──────────────┐
            ▼              ▼              ▼
      ┌──────────┐  ┌──────────┐  ┌──────────┐
      │ 文件操作  │  │ 分享操作  │  │ 用户操作  │
      └────┬─────┘  └────┬─────┘  └────┬─────┘
           │              │              │
           └──────────────┼──────────────┘
                          │
              ┌───────────▼───────────┐
              │      Spring Boot      │
              │    (Controller层)     │
              └───────────┬───────────┘
                          │
              ┌───────────▼───────────┐
              │      Service 层       │
              │  (业务逻辑处理)        │
              └───────────┬───────────┘
                          │
         ┌────────────────┼────────────────┐
         ▼                ▼                ▼
   ┌──────────┐   ┌──────────────┐  ┌──────────┐
   │  MySQL   │   │  UFOP (存储)  │  │  Redis   │
   │ 元数据   │   │  文件字节     │  │ Token/   │
   │          │   │              │  │ Session  │
   └──────────┘   └──────────────┘  └──────────┘
         │
         ▼
   ┌──────────────┐
   │Elasticsearch │
   │  文件搜索索引 │
   └──────────────┘
```

### 6.2 上传文件数据流

```
用户                                     服务端
 │                                        │
 │ GET /filetransfer/uploadfile           │
 │ ?identifier=MD5&totalSize=xxx          │
 │──────────────────────────────────────→│
 │                                        ├── 检查存储空间
 │                                        ├── 查 file 表：MD5存在？
 │                                        │   ├── 是：秒传，创建 userfile
 │                                        │   └── 否：查 uploadtask_detail
 │ ←──────────────────────────────────────│
 │  {skipUpload:true/false, uploaded:[]}  │
 │                                        │
 │ POST /filetransfer/uploadfile          │
 │ (multipart/form-data, 文件分片)         │
 │──────────────────────────────────────→│
 │                                        ├── UFOP Uploader.upload()
 │                                        ├── 分片完成？
 │                                        │   ├── 是：→ file 表
 │                                        │   │     → userfile 表
 │                                        │   │     → Image 表 (图片)
 │                                        │   │     → parseMusicFile (音频)
 │                                        │   │     → ES 索引
 │                                        │   └── 否：→ uploadtask_detail
 │ ←──────────────────────────────────────│
 │  {code:200, message:"success"}         │
```

### 6.3 文件删除与回收站数据流

```
删除文件：
  POST /file/deletefile {userFileId}
  ┌──────────────────────────────────────────────────────┐
  │ Service:                                              │
  │  1. userfile 表: UPDATE deleteFlag=1, deleteBatchNum  │
  │  2. recoveryfile 表: INSERT (userFileId, deleteTime,  │
  │                            deleteBatchNum)             │
  │  3. ES: DELETE /filesearch/_doc/{userFileId}          │
  └──────────────────────────────────────────────────────┘

还原文件：
  POST /recoveryfile/restorefile {deleteBatchNum, filePath}
  ┌──────────────────────────────────────────────────────┐
  │ Service:                                              │
  │  1. 按 deleteBatchNum 查所有 userfile                  │
  │  2. 逐个检查原路径是否有重名 → 自动重命名               │
  │  3. 目录：递归恢复父目录结构                           │
  │  4. UPDATE userfile: deleteFlag=0                     │
  │  5. DELETE recoveryfile: WHERE deleteBatchNum         │
  │  6. ES: 重新索引                                       │
  └──────────────────────────────────────────────────────┘
```

---

## 7. 数据库设计

### 7.1 核心表结构概览

| 表名 | 说明 | 主键类型 | 唯一约束 |
|------|------|----------|----------|
| user | 用户信息 | varchar(20) | telephone |
| role | 角色 | bigint | roleName |
| user_role | 用户角色关联 | - | (userId, roleId) |
| file | 物理文件 | varchar(20) | identifier (MD5) |
| userfile | 用户文件关系 | varchar(20) | (userId,filePath,fileName,extendName,deleteFlag,isDir) |
| filetype | 文件类型分类 | int | fileTypeName |
| fileextend | 文件扩展名 | varchar(100) PK | fileExtendName |
| fileclassification | 扩展名-分类关联 | bigint | (fileTypeId, fileExtendName) |
| recoveryfile | 回收站 | bigint auto | userFileId |
| share | 分享批次 | varchar(20) | - |
| sharefile | 分享文件关联 | varchar(20) | - |
| image | 图片元数据 | bigint auto | - |
| music | 音乐元数据 | varchar(20) | - |
| picturefile | 截图文件 | varchar(20) | - |
| uploadtask | 上传任务 | varchar(20) | - |
| uploadtaskdetail | 上传分片详情 | varchar(20) | - |
| sysparam | 系统参数 | bigint auto | - |
| userlogininfo | 用户登录记录 | bigint auto | - |
| notice | 公告 | bigint auto | - |

### 7.2 关键索引设计

- **userfile 唯一索引**：`(userId, filePath, fileName, extendName, deleteFlag, isDir)` — 保证同一用户同一路径下文件名唯一
- **file.identifier 索引** — MD5 秒传查询
- **recoveryfile.userFileId 唯一索引** — 防止重复进入回收站

### 7.3 数据库初始化

系统启动时 `JwtAuthenticationTokenFilter` 检查 `sysparam.version` 是否与配置文件中的 `qiwen.file.version` 一致。不一致时会抛出异常，提示执行 `import.sql`。

**import.sql 内容**：
- 创建默认管理员 (admin/admin)
- 创建角色（超级管理员、普通用户）
- 初始化文件类型分类数据（5大类 + 70+扩展名关联）
- 设置系统参数（存储总容量、初始化标识、版本号）

---

## 8. 技术要点与二次开发指引

### 8.1 理解项目的关键入口

作为后端开发者，建议按以下顺序阅读代码：

1. **启动类** → `FileApplication.java`：了解扫描范围、启用的特性
2. **安全机制** → `config/security/SecurityConfig.java` + `JwtAuthenticationTokenFilter.java`：理解认证授权流程
3. **实体关系** → `domain/UserFile.java` + `domain/FileBean.java`：理解核心数据模型
4. **API 接口** → `api/IUserFileService.java` + `api/IFiletransferService.java`：理解核心业务契约
5. **业务实现** → `service/FiletransferService.java`：理解上传下载的完整流程
6. **存储抽象** → UFOP 的 Uploader/Downloader/Deleter/Copier 接口：理解如何切换存储后端

### 8.2 常见二次开发场景

**场景1：新增存储后端**

```
1. 在 UFOP 项目中新增实现类（实现 Uploader/Downloader/Deleter 等接口）
2. 在 StorageTypeEnum 中新增枚举值
3. 在 UFOPFactory 中注册新的实现
4. 修改本项目 application.properties 中的 ufop.storage-type
```

**场景2：新增公开接口（无需登录）**

```
需要修改的文件（缺一不可）：
├── JwtAuthenticationTokenFilter.java
│   └── ignoreUri[] 数组：添加白名单 URL
└── SecurityConfig.java
    └── .antMatchers("newUrl").permitAll()
```

**场景3：新增文件类型支持**

```
1. fileextend 表：INSERT 新的扩展名
2. fileclassification 表：INSERT 扩展名与分类的关联
3. 如需在线预览 → 在 FiletransferController.preview() 中添加 MIME 处理
4. 如需 Office 编辑 → 在 OnlyOffice 的 files.docservice.edited-docs 配置中添加扩展名
```

**场景4：扩展用户信息字段**

```
1. domain/user/UserBean.java：添加字段 + @Column 注解
   → JPA 会自动更新表结构（ddl-auto=update）
2. dto/user/RegisterDTO.java：如需注册时填写
3. vo/user/UserLoginVo.java：如需登录时返回
```

### 8.3 技术注意事项

1. **双 ORM 协调**
   - 新增实体时必须同时加 `@Entity` + `@TableName` + `@Table` 注解
   - 复杂查询写在 `resources/mapper/*.xml` 中
   - 简单查询使用 MyBatis-Plus 的 LambdaQueryWrapper

2. **日期时间格式**
   - 所有时间字段使用 `varchar(25)` 存储，格式 `yyyy-MM-dd HH:mm:ss`
   - 通过 `DateUtil.getCurrentTime()` 获取当前时间字符串

3. **ID 生成策略**
   - 实体使用雪花算法 ID：`IdUtil.getSnowflakeNextIdStr()`
   - JPA `@GeneratedValue(strategy = GenerationType.AUTO)` + MyBatis `@TableId(type = IdType.AUTO)`

4. **事务管理**
   - Service 类使用 `@Transactional(rollbackFor=Exception.class)`
   - Controller 层仅在 `saveShareFile` 等需要跨多个 Service 调用时使用事务

5. **Elasticsearch**
   - ES 为可选依赖，启动失败不影响基本文件操作
   - 搜索异常已在 `ElasticSearchConfig` 和 `FileDealComp` 中 catch 处理

6. **异步任务**
   - 使用 `@EnableScheduling` + 自定义线程池（AsyncThreadPool）
   - ES 同步、音乐解析、文件解压等耗时操作使用线程池异步执行
   - TaskController 中的定时任务用于目录健康检查和 ES 全量同步

### 8.4 调试建议

- **API 文档地址**：启动后访问 `/doc.html`（SpringDoc Swagger UI）
- **查看日志**：日志文件路径在 `application.properties` 中配置（`logging.file.name`）
- **安全调试**：如需暂时关闭认证，可在 `SecurityConfig` 中临时放开 `.antMatchers("/**").permitAll()`
- **数据库监控**：H2 Console 在 `/h2-console`（已放行白名单）

---

> 本文档基于项目源码分析生成，版本：v1.2.8-SNAPSHOT。如有更新请同步修改。
