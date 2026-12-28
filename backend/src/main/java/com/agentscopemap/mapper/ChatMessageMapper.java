// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.agentscopemap.domain.entity.ChatMessage;
import org.apache.ibatis.annotations.Mapper;

/** 对话消息表（{@code chat_message}）MyBatis-Plus 数据访问接口 */
@Mapper
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {
}
