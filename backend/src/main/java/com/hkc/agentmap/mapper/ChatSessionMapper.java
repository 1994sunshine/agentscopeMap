// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.hkc.agentmap.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hkc.agentmap.domain.entity.ChatSession;
import org.apache.ibatis.annotations.Mapper;

/** 对话会话表（{@code chat_session}）MyBatis-Plus 数据访问接口 */
@Mapper
public interface ChatSessionMapper extends BaseMapper<ChatSession> {
}
