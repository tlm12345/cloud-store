package com.qiwenshare.file.config.collabora;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "collabora")
public class CollaboraProperties {

    /**
     * 是否启用 Collabora Online 集成
     */
    private boolean enabled = true;

    /**
     * Collabora Online 服务器地址，例如 https://192.168.28.170:9980
     */
    private String serverUrl = "https://192.168.28.170:9980";

    /**
     * Collabora 版本 hash，从 /hosting/discovery 的 urlsrc 路径中提取
     * 例如 f0f0f2a66a
     * 如果为空，启动时自动从 discovery 获取
     */
    private String versionHash = "";

}
