package com.crawler.flow.core.executor.shape;

import java.util.Map;

import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.CrawlerNode;
import org.springframework.stereotype.Component;

/**
 * 开始执行器
 * @author Administrator
 *
 */
@Component
public class StartExecutor implements ShapeExecutor{

	@Override
	public void execute(CrawlerNode node, CrawlerContext context, Map<String,Object> variables) {
		
	}

	@Override
	public String supportShape() {
		return "start";
	}

}
