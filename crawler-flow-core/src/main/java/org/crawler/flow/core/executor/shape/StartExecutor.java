package org.crawler.flow.core.executor.shape;

import java.util.Map;

import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.CrawlerNode;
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
