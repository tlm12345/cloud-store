package com.qiwenshare.file.vo.collabora;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * WOPI CheckFileInfo 响应对象
 *
 * 字段命名遵循 WOPI 协议规范（大写驼峰）
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CheckFileInfoVO {

    @JsonProperty("BaseFileName")
    private String baseFileName;

    @JsonProperty("Size")
    private Long size;

    @JsonProperty("Version")
    private String version;

    @JsonProperty("OwnerId")
    private String ownerId;

    @JsonProperty("UserId")
    private String userId;

    @JsonProperty("UserFriendlyName")
    private String userFriendlyName;

    @JsonProperty("UserCanWrite")
    private Boolean userCanWrite;

    @JsonProperty("ReadOnly")
    private Boolean readOnly;

    @JsonProperty("PostMessageOrigin")
    private String postMessageOrigin;

    @JsonProperty("LicenseCheckForEditRight")
    private Boolean licenseCheckForEditRight;

}
