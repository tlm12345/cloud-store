package com.qiwenshare.file.controller;

import com.alibaba.fastjson2.JSONObject;
import com.qiwenshare.common.result.RestResult;
import com.qiwenshare.common.util.security.JwtUser;
import com.qiwenshare.common.util.security.SessionUtil;
import com.qiwenshare.file.api.IFileService;
import com.qiwenshare.file.api.IUserFileService;
import com.qiwenshare.file.api.IUserService;
import com.qiwenshare.file.component.FileDealComp;
import com.qiwenshare.file.config.collabora.CollaboraProperties;
import com.qiwenshare.file.domain.FileBean;
import com.qiwenshare.file.domain.UserFile;
import com.qiwenshare.file.domain.user.UserBean;
import com.qiwenshare.file.vo.collabora.CheckFileInfoVO;
import com.qiwenshare.ufop.factory.UFOPFactory;
import com.qiwenshare.ufop.operation.download.Downloader;
import com.qiwenshare.ufop.operation.download.domain.DownloadFile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Tag(name = "collabora", description = "Collabora Online 文档在线编辑/预览接口，采用 WOPI 协议")
@RestController
@Slf4j
public class CollaboraController {

    public static final String CURRENT_MODULE = "Collabora文件操作接口";

    @Resource
    IUserService userService;
    @Resource
    IUserFileService userFileService;
    @Resource
    IFileService fileService;
    @Resource
    FileDealComp fileDealComp;
    @Resource
    UFOPFactory ufopFactory;
    @Autowired
    CollaboraProperties collaboraProperties;

    @Value("${deployment.host}")
    private String deploymentHost;
    @Value("${server.port}")
    private String port;
    /**
     * WOPI 回调地址的主机部分，Collabora 服务器通过此地址访问 Java 后端。
     * 场景：Collabora 和 SSH 隧道在同一台机器时，用 127.0.0.1 走回路最可靠。
     * 默认使用 deployment.host，如果存在 SSH 隧道等场景可独立配置为 127.0.0.1。
     */
    @Value("${collabora.wopi.host:${deployment.host}}")
    private String wopiHost;
    /**
     * WOPI 回调端口，用于 Collabora 服务器访问本服务的端口。
     * 默认使用 server.port，如果存在 SSH 隧道等场景可独立配置。
     */
    @Value("${collabora.wopi.port:${server.port}}")
    private String wopiPort;

    /**
     * 前端 iframe 加载 Collabora 的基础地址。
     * 为空时直接使用 Collabora 服务器地址；设为 "/collabora-proxy" 等相对路径时可绕过 CSP frame-ancestors 限制。
     */
    @Value("${collabora.iframe-base-url:}")
    private String iframeBaseUrl;

    /**
     * Collabora 版本 hash，从 /hosting/discovery 获取并缓存
     */
    private String versionHash;

    /**
     * 启动时从 Collabora discovery 获取版本 hash
     */
    @PostConstruct
    public void initVersionHash() {
        // 优先使用配置中的 hash
        if (StringUtils.isNotEmpty(collaboraProperties.getVersionHash())) {
            this.versionHash = collaboraProperties.getVersionHash();
            log.info("Collabora version hash from config: {}", versionHash);
            return;
        }
        // 从 discovery 自动获取
        try {
            String discoveryUrl = collaboraProperties.getServerUrl() + "/hosting/discovery";
            log.info("Fetching Collabora discovery from: {}", discoveryUrl);
            URL url = new URL(discoveryUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("GET");

            if (conn.getResponseCode() == 200) {
                java.util.Scanner scanner = new java.util.Scanner(conn.getInputStream(), StandardCharsets.UTF_8.name())
                        .useDelimiter("\\A");
                String xml = scanner.hasNext() ? scanner.next() : "";
                scanner.close();

                // 从 urlsrc 路径中提取版本 hash，例如 /browser/f0f0f2a66a/cool.html
                Pattern pattern = Pattern.compile("/browser/([a-f0-9]+)/cool\\.html");
                Matcher matcher = pattern.matcher(xml);
                if (matcher.find()) {
                    this.versionHash = matcher.group(1);
                    log.info("Collabora version hash from discovery: {}", versionHash);
                } else {
                    log.warn("Failed to extract version hash from Collabora discovery, using empty hash");
                    this.versionHash = "";
                }
            } else {
                log.warn("Collabora discovery returned status: {}", conn.getResponseCode());
                this.versionHash = "";
            }
            conn.disconnect();
        } catch (Exception e) {
            log.warn("Failed to fetch Collabora discovery: {}", e.getMessage());
            this.versionHash = "";
        }
    }

    /**
     * 前端调用：获取编辑模式的 Collabora iframe URL
     */
    @Operation(summary = "编辑office文件", description = "返回 Collabora Online 编辑模式的 iframe URL", tags = {"collabora"})
    @PostMapping("/collabora/edit")
    public RestResult<Object> editOfficeFile(HttpServletRequest request, @RequestBody JSONObject param) {
        return buildCollaboraUrl(request, param.getString("userFileId"), true);
    }

    /**
     * 前端调用：获取预览模式的 Collabora iframe URL
     */
    @Operation(summary = "预览office文件", description = "返回 Collabora Online 预览模式的 iframe URL", tags = {"collabora"})
    @PostMapping("/collabora/preview")
    public RestResult<Object> previewOfficeFile(HttpServletRequest request, @RequestBody JSONObject param) {
        return buildCollaboraUrl(request, param.getString("userFileId"), false);
    }

    private RestResult<Object> buildCollaboraUrl(HttpServletRequest request, String userFileId, boolean canEdit) {
        RestResult<Object> result = new RestResult<>();
        log.info("user had invoked edit file interface!!!!");
        try {
            if (StringUtils.isEmpty(userFileId)) {
                return RestResult.fail().message("userFileId 不能为空");
            }
            JwtUser loginUser = SessionUtil.getSession();
            UserFile userFile = userFileService.getById(userFileId);
            if (userFile == null) {
                return RestResult.fail().message("文件不存在");
            }
            // 权限校验：只能编辑/预览自己的文件
            if (!userFile.getUserId().equals(loginUser.getUserId())) {
                return RestResult.fail().message("没有权限操作该文件");
            }

            String token = request.getHeader("token");
            // 去掉可能的 Bearer 前缀，Collabora 只需要纯 JWT
            if (token != null && token.toLowerCase().startsWith("bearer ")) {
                token = token.substring(7).trim();
            }
            // 构造 WOPI 文件源地址（Collabora 服务器回调此地址获取文件内容和元数据）
            // 注意：access_token 不要放在 WOPISrc 中，由 Collabora 自动从 iframe URL 参数中取出并追加到 WOPI 请求
            String wopiPathPrefix = canEdit ? "/wopi/files/" : "/wopi/view/files/";
            String wopiSrc = request.getScheme() + "://" + wopiHost + ":" + wopiPort
                    + wopiPathPrefix + userFileId;

            // WOPISrc 通过 query parameter 传递（避免路径编码问题）
            String encodedWopiSrc = URLEncoder.encode(wopiSrc, StandardCharsets.UTF_8.toString());

            // 构造 Collabora iframe URL
            // 格式：/browser/<versionHash>/cool.html?WOPISrc=<encoded>&access_token=<token>
            // versionHash 从 /hosting/discovery 自动获取
            String wopiClientPath = StringUtils.isNotEmpty(versionHash)
                    ? "/browser/" + versionHash + "/cool.html"
                    : "/browser/cool.html";
            // iframeBaseUrl 为空时直连 Collabora 服务器，否则走代理路径（绕过 CSP frame-ancestors）
            String iframeBase = StringUtils.isNotEmpty(iframeBaseUrl)
                    ? iframeBaseUrl
                    : collaboraProperties.getServerUrl();
            String iframeUrl = iframeBase
                    + wopiClientPath
                    + "?WOPISrc=" + encodedWopiSrc
                    + "&access_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8.toString());
            log.info("Collabora iframeUrl: {}", iframeUrl);

            JSONObject jsonObject = new JSONObject();
            jsonObject.put("iframeUrl", iframeUrl);
            jsonObject.put("fileName", userFile.getFileName() + "." + userFile.getExtendName());
            result.setData(jsonObject);
            result.setCode(200);
            result.setMessage(canEdit ? "获取编辑链接成功！" : "获取预览链接成功！");
        } catch (Exception e) {
            log.error("buildCollaboraUrl error", e);
            result.setCode(500);
            result.setMessage("服务器错误！");
        }
        return result;
    }

    // ========================= WOPI Protocol =========================

    /**
     * WOPI CheckFileInfo — Collabora 服务器调用，获取文件元数据
     */
    @GetMapping({"/wopi/files/{userFileId}", "/wopi/view/files/{userFileId}"})
    public CheckFileInfoVO checkFileInfo(@PathVariable("userFileId") String userFileId,
                                          HttpServletRequest request,
                                          HttpServletResponse response) {
        String token = extractAccessToken(request);
        log.info("WOPI CheckFileInfo request, userFileId={}, token present={}", userFileId, StringUtils.isNotEmpty(token));
        String userId = userService.getUserIdByToken(token);
        if (StringUtils.isEmpty(userId)) {
            log.warn("WOPI CheckFileInfo unauthorized, userFileId={}", userFileId);
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return null;
        }

        UserFile userFile = userFileService.getById(userFileId);
        if (userFile == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return null;
        }

        // 权限校验
        if (!userFile.getUserId().equals(userId)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return null;
        }

        FileBean fileBean = fileService.getById(userFile.getFileId());
        if (fileBean == null) {
            log.warn("WOPI CheckFileInfo file not found, fileId={}", userFile.getFileId());
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return null;
        }

        UserBean userBean = userService.getById(userId);
        boolean userCanWrite = isEditRequest(request);

        CheckFileInfoVO vo = new CheckFileInfoVO();
        vo.setBaseFileName(userFile.getFileName() + "." + userFile.getExtendName());
        vo.setSize(fileBean.getFileSize() != null ? fileBean.getFileSize() : 0L);
        vo.setVersion(fileBean.getFileId());
        vo.setOwnerId(userFile.getUserId());
        vo.setUserId(userId);
        vo.setUserFriendlyName(userBean != null ? userBean.getUsername() : userId);
        vo.setUserCanWrite(userCanWrite);
        vo.setReadOnly(!userCanWrite);
        // vo.setPostMessageOrigin(request.getScheme() + "://" + deploymentHost + ":" + port);
        vo.setPostMessageOrigin(request.getScheme() + "://" + deploymentHost);

        log.info("WOPI CheckFileInfo success, userFileId={}, baseFileName={}, size={}, canWrite={}",
                userFileId, vo.getBaseFileName(), vo.getSize(), userCanWrite);
        return vo;
    }

    /**
     * WOPI GetFile — Collabora 服务器调用，获取文件二进制内容
     */
    @GetMapping({"/wopi/files/{userFileId}/contents", "/wopi/view/files/{userFileId}/contents"})
    public void getFile(@PathVariable("userFileId") String userFileId,
                        HttpServletRequest request,
                        HttpServletResponse response) throws IOException {
        String token = extractAccessToken(request);
        String userId = userService.getUserIdByToken(token);
        if (StringUtils.isEmpty(userId)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        UserFile userFile = userFileService.getById(userFileId);
        if (userFile == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        if (!userFile.getUserId().equals(userId)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        FileBean fileBean = fileService.getById(userFile.getFileId());
        if (fileBean == null) {
            log.warn("WOPI GetFile file not found, fileId={}", userFile.getFileId());
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        log.info("WOPI GetFile request, userFileId={}, fileUrl={}", userFileId, fileBean.getFileUrl());

        // WOPI GetFile 返回原始文件内容，不使用 Content-Disposition: attachment
        response.setContentType("application/octet-stream");

        Downloader downloader = ufopFactory.getDownloader(fileBean.getStorageType());
        DownloadFile downloadFile = new DownloadFile();
        downloadFile.setFileUrl(fileBean.getFileUrl());
        InputStream inputStream = null;
        OutputStream outputStream = null;
        try {
            inputStream = downloader.getInputStream(downloadFile);
            outputStream = response.getOutputStream();
            IOUtils.copy(inputStream, outputStream);
        } catch (Exception e) {
            log.error("WOPI GetFile 读取文件失败", e);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        } finally {
            IOUtils.closeQuietly(inputStream);
            IOUtils.closeQuietly(outputStream);
            if (downloadFile.getOssClient() != null) {
                downloadFile.getOssClient().shutdown();
            }
        }
    }

    /**
     * WOPI PutFile — Collabora 服务器调用，保存编辑后的文件
     */
    @PostMapping({"/wopi/files/{userFileId}/contents", "/wopi/view/files/{userFileId}/contents"})
    public void putFile(@PathVariable("userFileId") String userFileId,
                        HttpServletRequest request,
                        HttpServletResponse response) throws IOException {
        String token = extractAccessToken(request);
        String userId = userService.getUserIdByToken(token);
        if (StringUtils.isEmpty(userId)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        // 预览模式下不允许保存
        if (!isEditRequest(request)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        UserFile userFile = userFileService.getById(userFileId);
        if (userFile == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        if (!userFile.getUserId().equals(userId)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        FileBean fileBean = fileService.getById(userFile.getFileId());
        if (fileBean == null) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        try {
            // 如果文件被多处引用，先拷贝一份，避免影响其他用户
            Long pointCount = fileService.getFilePointCount(userFile.getFileId());
            String fileUrl = fileBean.getFileUrl();
            if (pointCount > 1) {
                fileUrl = fileDealComp.copyFile(fileBean, userFile);
            }

            // 保存文件流
            InputStream inputStream = request.getInputStream();
            fileDealComp.saveFileInputStream(fileBean.getStorageType(), fileUrl, inputStream);

            // 重新计算 MD5 和文件大小
            DownloadFile downloadFile = new DownloadFile();
            downloadFile.setFileUrl(fileBean.getFileUrl());
            InputStream md5InputStream = ufopFactory.getDownloader(fileBean.getStorageType()).getInputStream(downloadFile);
            String md5Str = DigestUtils.md5Hex(md5InputStream);
            IOUtils.closeQuietly(md5InputStream);

            int fileLength = request.getContentLength();
            log.info("WOPI PutFile 当前修改文件大小为：{}" , fileLength);

            fileService.updateFileDetail(userFile.getUserFileId(), md5Str, fileLength);

            response.setStatus(HttpServletResponse.SC_OK);
        } catch (Exception e) {
            log.error("WOPI PutFile 保存文件失败", e);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * 判断当前 WOPI 请求是否为编辑请求。
     * 通过请求路径区分：/wopi/files/* → 编辑模式；/wopi/view/* → 预览模式（只读）
     */
    private boolean isEditRequest(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !uri.contains("/view/");
    }

    /**
     * 从 WOPI 请求中提取 access_token，兼容 Bearer 前缀
     */
    private String extractAccessToken(HttpServletRequest request) {
        String token = request.getParameter("access_token");
        if (StringUtils.isEmpty(token)) {
            // 尝试从 Authorization header 获取（部分 WOPI 客户端会这样传）
            String header = request.getHeader("Authorization");
            if (StringUtils.isNotEmpty(header) && header.toLowerCase().startsWith("bearer ")) {
                token = header.substring(7).trim();
            }
        }
        if (token != null && token.toLowerCase().startsWith("bearer ")) {
            token = token.substring(7).trim();
        }
        return token;
    }

    // ========================= Collabora 反向代理 =========================

    /**
     * 反向代理 Collabora Online 的静态资源（HTML/JS/CSS/图片等），
     * 让浏览器侧看到同源内容，彻底避免 CSP/frame-ancestors/跨域限制。
     * WebSocket 连接仍由浏览器直连 Collabora 服务器（通过 server_name 配置）。
     */
    @RequestMapping(value = "/collabora-proxy/**", method = {RequestMethod.GET, RequestMethod.POST})
    public void proxyCollabora(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String targetPath = request.getRequestURI().substring(request.getRequestURI().indexOf("/collabora-proxy") + "/collabora-proxy".length());
        String queryString = request.getQueryString();
        String targetUrl = collaboraProperties.getServerUrl() + targetPath;
        if (StringUtils.isNotEmpty(queryString)) {
            targetUrl += "?" + queryString;
        }

        log.debug("Proxying {} to: {}", request.getMethod(), targetUrl);

        java.net.URL url = new java.net.URL(targetUrl);
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
        conn.setRequestMethod(request.getMethod());
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(60_000);

        // 透传必要的请求头
        String reqContentType = request.getContentType();
        if (StringUtils.isNotEmpty(reqContentType)) {
            conn.setRequestProperty("Content-Type", reqContentType);
        }

        // 如果是 POST，转发请求体
        if ("POST".equalsIgnoreCase(request.getMethod())) {
            conn.setDoOutput(true);
            InputStream bodyStream = request.getInputStream();
            OutputStream connOut = conn.getOutputStream();
            IOUtils.copy(bodyStream, connOut);
            IOUtils.closeQuietly(connOut);
            IOUtils.closeQuietly(bodyStream);
        }

        int status = conn.getResponseCode();
        response.setStatus(status);

        // 透传响应 Content-Type
        String respContentType = conn.getContentType();
        if (StringUtils.isNotEmpty(respContentType)) {
            response.setContentType(respContentType);
        }

        // 读取完整响应体
        InputStream inputStream = (status >= 400) ? conn.getErrorStream() : conn.getInputStream();
        byte[] bodyBytes = null;
        if (inputStream != null) {
            bodyBytes = IOUtils.toByteArray(inputStream);
            IOUtils.closeQuietly(inputStream);
        }

        // HTML 响应：移除 CSP meta 标签 + 重写绝对路径（加上代理前缀）
        if (bodyBytes != null && respContentType != null
                && respContentType.toLowerCase().contains("text/html")) {
            String body = new String(bodyBytes, StandardCharsets.UTF_8);
            // 移除内嵌 <meta> CSP 标签
            body = body.replaceAll("<meta\\s+http-equiv=\"Content-Security-Policy\"[^>]*>", "");
            // 重写绝对路径：/xxx → /collabora-proxy/xxx
            // 排除：//协议相对URL、已带代理前缀的路径
            body = body.replaceAll(
                    "(src|href|action)=[\"'](/(?!/)(?!collabora-proxy/)[^\"'\\s]+)[\"']",
                    "$1=\"/collabora-proxy$2\"");
            bodyBytes = body.getBytes(StandardCharsets.UTF_8);
            response.setContentLength(bodyBytes.length);
        }

        // 写入响应
        if (bodyBytes != null) {
            OutputStream outputStream = response.getOutputStream();
            outputStream.write(bodyBytes);
            IOUtils.closeQuietly(outputStream);
        }
        conn.disconnect();
    }

}
