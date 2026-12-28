// SPDX-FileCopyrightText: 2026 AgentScopeMap Contributors
// SPDX-License-Identifier: MIT

package com.agentscopemap.tool.amap;

import com.agentscopemap.agent.context.MapTurnContext;
import com.agentscopemap.client.AmapApiClient;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 高德天气预报查询工具。
 */
@Component
@RequiredArgsConstructor
public class AmapWeatherTools {

    private final AmapApiClient amapApiClient;

    /** 天气查询工具：按城市名称或 adcode 拉取高德未来多日天气预报并返回精简预报列表 */
    @Tool(name = "amap_weather", description = "天气查询：根据城市名称或行政区划编码（adcode）查询未来天气预报", readOnly = true)
    public Map<String, Object> weather(
            @ToolParam(name = "city", description = "城市名称或 adcode，例如：上海市、310000") String city,
            MapTurnContext turnContext
    ) {
        Map<String, Object> raw = amapApiClient.queryWeather(city);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> forecasts = (List<Map<String, Object>>) raw.get("forecasts");
        List<Map<String, Object>> cleaned = new ArrayList<>();
        if (forecasts != null) {
            for (Map<String, Object> f : forecasts) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("city", f.get("city"));
                item.put("adcode", f.get("adcode"));
                item.put("province", f.get("province"));
                item.put("reporttime", f.get("reporttime"));
                item.put("casts", f.get("casts"));
                cleaned.add(item);
            }
        }
        return Map.of("forecasts", cleaned);
    }
}
