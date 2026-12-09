package com.campusai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CreateMessageRequest {

    public static final String REQUEST_ID_PATTERN =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @NotBlank(message = "消息内容不能为空")
    @Size(max = 50000, message = "消息内容不能超过50000个字符")
    private String content;

    @Pattern(
            regexp = "standard|thinking|pro|kimi|glm",
            message = "不支持的模型档位"
    )
    private String model;

    @Pattern(regexp = REQUEST_ID_PATTERN, message = "请求编号格式无效")
    private String requestId;
}
