package org.crawler.flow.listener;

import org.crawler.flow.context.CrawlerContext;

public interface CrawlerListener {

	/**
	 * 开始执行之前
	 */
	public void beforeStart(CrawlerContext context);
	
	/**
	 * 执行完毕之后
	 */
	public void afterEnd(CrawlerContext context);
	
}
