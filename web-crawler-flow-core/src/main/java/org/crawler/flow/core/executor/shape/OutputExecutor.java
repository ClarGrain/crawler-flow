package org.crawler.flow.core.executor.shape;

import java.util.List;
import java.util.Map;

import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.CrawlerNode;
import org.crawler.flow.model.CrawlerOutput;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 输出执行器
 * @author Administrator
 *
 */
@Component
public class OutputExecutor implements ShapeExecutor{
	
	public static final String OUTPUT_NAME = "output-name";
	
	public static final String OUTPUT_VALUE = "output-value";
	
	@Autowired
	private ExpressionEngine engine;

	@Override
	public void execute(CrawlerNode node, CrawlerContext context, Map<String,Object> variables) {
		CrawlerOutput output = new CrawlerOutput();
		output.setNodeName(node.getNodeName());
		output.setNodeId(node.getNodeId());
		List<Map<String, String>> outputs = node.getListJsonValue(OUTPUT_NAME,OUTPUT_VALUE);
		for (Map<String, String> item : outputs) {
			Object value = null;
			String outputValue = item.get(OUTPUT_VALUE);
			String outputName = item.get(OUTPUT_NAME);
			try {
				value = engine.execute(outputValue, variables);
				context.debug("输出{}={}", outputName,value);
			} catch (Exception e) {
				context.error("输出{}出错，异常信息：{}", outputName,e);
                if (context.isTrial()) throw new IllegalArgumentException("安全试跑输出求值失败", e);
			}
			output.addOutput(outputName, value);
		}
		context.addOutput(output);
	}

	@Override
	public String supportShape() {
		return "output";
	}

	@Override
	public boolean isThread() {
		return false;
	}
}
