// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.config;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 拦截器配置：注册标准分页插件，替代手写 {@code .last("LIMIT ...")} 字符串拼接。
 */
@Configuration
public class MybatisPlusConfig {

    private static final long MAX_PAGE_LIMIT = 200L;

    /** 注册 MyBatis-Plus 拦截器链并挂载标准分页插件（单页最大 200 条防深分页溢出） */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor paginationInterceptor = new PaginationInnerInterceptor();
        paginationInterceptor.setMaxLimit(MAX_PAGE_LIMIT);
        interceptor.addInnerInterceptor(paginationInterceptor);
        return interceptor;
    }
}
