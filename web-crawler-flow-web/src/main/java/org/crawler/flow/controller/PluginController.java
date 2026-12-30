package org.crawler.flow.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 插件清单接口：
 * GET /crawler/plugins -> JsonBean{functions:[表达式函数prefix...], shapes:[节点shape...]}
 * 含 Spring bean 与 ServiceLoader(SPI) 插件合并后的全部注册项（均排序）。
 * 插件开发：在插件 jar 的 META-INF/services/ 下声明
 * org.crawler.flow.executor.FunctionExecutor / ShapeExecutor / FunctionExtension 实现类。
 */
@RestController
@RequestMapping("/crawler")
public class PluginController {

	private final Crawler crawler;
	private final ExpressionEngine expressionEngine;

	public PluginController(Crawler crawler, ExpressionEngine expressionEngine) {
		this.crawler = crawler;
		this.expressionEngine = expressionEngine;
	}

	@GetMapping("/plugins")
	public JsonBean<Map<String, Object>> plugins() {
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("functions", expressionEngine.functionPrefixes());
		data.put("shapes", crawler.shapeNames());
		return new JsonBean<>(data);
	}
}
