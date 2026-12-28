// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.domain.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户注册请求体（{@code POST /api/v1/auth/register}）。
 */
@Data
public class RegisterRequest {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 32, message = "用户名长度须在 3 到 32 个字符之间")
    @Pattern(regexp = "^[a-zA-Z0-9_.-]+$", message = "用户名仅允许字母、数字及 _ . -")
    private String username;

    @NotBlank(message = "密码不能为空")
    @Size(min = 6, max = 64, message = "密码长度须在 6 到 64 个字符之间")
    private String password;

    @Size(max = 100, message = "昵称长度不能超过 100 个字符")
    private String nickname;

    @Email(message = "邮箱格式不合法")
    @Size(max = 128, message = "邮箱长度不能超过 128 个字符")
    private String email;
}
