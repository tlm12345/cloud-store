# Collabora Online 部署与集成文档

## 一、服务器部署 Collabora Online (Docker)

### 1. 准备工作

```bash
# 拉取镜像
docker pull collabora/code

# 导出默认配置文件（用临时容器 + docker cp）
docker run -d --name temp-collabora collabora/code
sleep 3
docker cp temp-collabora:/etc/coolwsd/coolwsd.xml /tmp/coolwsd.xml
docker stop temp-collabora && docker rm temp-collabora
```

### 2. 修改配置文件 `/tmp/coolwsd.xml`

必须修改以下 3 项：

| 配置项 | 路径 | 修改为 | 说明 |
|--------|------|--------|------|
| frame_ancestors | `<net><frame_ancestors>` | `*` | 允许任何来源 iframe 嵌入 |
| WOPI host | `<storage><wopi><host>` | `.*` | 允许所有 WOPI 主机 |
| server_name | `<server_name>` | `你的域名或IP:9980` | WebSocket 连接地址 |

关键配置片段：

```xml
<!-- 1. CSP: 允许 iframe 嵌入 -->
<frame_ancestors desc="..." type="string" default="">*</frame_ancestors>

<!-- 2. WOPI 存储: 允许所有主机 -->
<storage desc="Backend storage">
    <wopi desc="Allow/deny wopi storage." allow="true">
        <host desc="Regex pattern of hostname to allow." allow="true">.*</host>
    </wopi>
</storage>

<!-- 3. 外部访问地址 -->
<server_name desc="External hostname:port" type="string" default="">你的IP:9980</server_name>
```

### 3. 启动容器

**云服务器部署（标准方式）：**
```bash
docker run -d -p 9980:9980 \
  -e "server_name=<你的公网IP或域名>:9980" \
  -v /tmp/coolwsd.xml:/etc/coolwsd/coolwsd.xml \
  --name collabora \
  --restart unless-stopped \
  collabora/code
```

**如果后端和 Collabora 在同一台机器上，且网络不通（Docker 桥接隔离）：**
```bash
docker run -d --network host \
  -e "server_name=<你的IP>:9980" \
  -v /tmp/coolwsd.xml:/etc/coolwsd/coolwsd.xml \
  --name collabora \
  --restart unless-stopped \
  collabora/code
```

### 4. 验证部署

```bash
# 确认服务运行
curl -k https://<IP>:9980/hosting/discovery 2>/dev/null | head -5

# 确认版本 hash（后端集成需要）
curl -k https://<IP>:9980/hosting/discovery 2>/dev/null | grep -oP '/browser/\K[a-f0-9]+'
```

---

## 二、后端 WOPI 集成

### 1. application.properties 配置

```properties
# Collabora Online 配置
collabora.enabled=true
collabora.server.url=https://<Collabora服务器IP>:9980
# 版本 hash 留空则自动从 /hosting/discovery 获取
collabora.version-hash=

# 后端部署地址（Collabora 服务器需能访问此地址）
deployment.host=<后端服务器IP>
server.port=8080
```

### 2. WOPI 端点实现

需要实现 3 个 WOPI 协议端点：

| 端点 | 方法 | 说明 |
|------|------|------|
| `/wopi/files/{fileId}` | GET | 返回文件元信息 (CheckFileInfo) |
| `/wopi/files/{fileId}/contents` | GET | 返回文件二进制内容 (GetFile) |
| `/wopi/files/{fileId}/contents` | POST | 保存编辑后的文件 (PutFile) |

关键实现要点：

- **CheckFileInfo** 返回 JSON，字段遵循 WOPI 规范（大写驼峰命名）
- **PostMessageOrigin** 设置为前端页面的 origin
- **access_token 验证**：从 query 参数提取 token，JWT 解析获取 userId
- 编辑/预览通过不同路径区分：`/wopi/files/`（编辑）和 `/wopi/view/files/`（只读）

### 3. iframe URL 构造

```
格式: https://<Collabora服务器>/browser/<versionHash>/cool.html?WOPISrc=<URL编码的WOPI源>&access_token=<JWT_TOKEN>

示例: https://192.168.28.170:9980/browser/f0f0f2a66a/cool.html?WOPISrc=http%3A%2F%2F192.168.28.46%3A8080%2Fwopi%2Ffiles%2F123&access_token=eyJhbG...
```

**关键点：**
- `versionHash` 从 `/hosting/discovery` 自动获取（启动时缓存）
- WOPISrc 使用 **单次** URL 编码（query 参数，非路径嵌入）
- access_token 也做 URL 编码

### 4. Spring Security 放行

```java
// SecurityConfig.java — 放行 WOPI 端点
.antMatchers("/wopi/**").permitAll()

// JwtAuthenticationTokenFilter.java — 绕过 JWT 认证
if (requestUri.startsWith("/wopi/")) {
    chain.doFilter(request, response);
    return;
}
```

---

## 三、前端 iframe 集成

### 1. Vue 组件关键代码

```javascript
// 获取编辑链接
editCollaboraFile({ userFileId }).then(res => {
    this.iframeUrl = res.data.iframeUrl  // 设置 iframe src
})

// WOPI postMessage 握手（iframe 模式必须）
window.addEventListener('message', (event) => {
    const data = event.data
    if (data.MessageId === 'App_LoadingStatus') {
        // Collabora 就绪，回复握手信号
        iframe.contentWindow.postMessage(JSON.stringify({
            MessageId: 'Host_PostmessageReady',
            SendTime: Date.now(),
            Values: {}
        }), '*')
    }
    if (data.MessageId === 'UI_Close') {
        // 用户关闭编辑器
    }
})
```

### 2. 模板

```html
<iframe id="collabora-iframe" :src="iframeUrl" frameborder="0" allowfullscreen></iframe>
```

---

## 四、故障排查清单

| 现象 | 可能原因 | 解决 |
|------|---------|------|
| 网页似乎有问题 | SSL 证书不受信任 | 浏览器直接访问 iframe URL，接受证书后刷新 |
| ERR_CONNECTION_REFUSED | 容器网络隔离 | 使用 `--network host` 模式 |
| Unauthorized WOPI host | WOPI host 不在白名单 | coolwsd.xml 中 `<host>.*</host>` |
| iframe 白屏 | CSP frame-ancestors 拒绝 | coolwsd.xml 中 `<frame_ancestors>*</frame_ancestors>` |
| 后端无 WOPI 请求 | Collabora 无法访问后端 | 从容器内 curl 后端地址验证连通性 |
| File not found: /browser/cool.html | 缺少版本 hash | 从 discovery 获取 hash，URL 中使用 `/browser/<hash>/cool.html` |
| 400 Bad Request | URL 格式错误 | WOPISrc 放 query 参数而非路径 |
| WebSocket 连接到 localhost | server_name 未配置 | 设置 `server_name=<实际IP>:9980` |

---

## 五、快速检查命令

```bash
# 检查 Collabora 运行状态
curl -k https://<IP>:9980/

# 获取 discovery（含版本 hash）
curl -k https://<IP>:9980/hosting/discovery | grep 'urlsrc'

# 测试 WOPI 端点
curl "http://<后端IP>:8080/wopi/files/<fileId>?access_token=<token>"

# 查看 Collabora 日志
docker logs collabora --tail 50 2>&1 | grep -i "error\|wopi\|checkfileinfo"

# 从容器测试后端连通性
docker exec collabora sh -c 'timeout 5 bash -c "echo > /dev/tcp/<后端IP>/8080 && echo OK" || echo FAIL'
```
