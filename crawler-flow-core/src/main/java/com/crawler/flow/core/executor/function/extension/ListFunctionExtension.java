package com.crawler.flow.core.executor.function.extension;

import java.util.List;

import org.apache.commons.lang3.StringUtils;
import com.crawler.flow.annotation.Comment;
import com.crawler.flow.annotation.Example;
import com.crawler.flow.executor.FunctionExtension;
import org.springframework.stereotype.Component;


@Component
public class ListFunctionExtension implements FunctionExtension{

	@Override
	public Class<?> support() {
		return List.class;
	}
	
	@Comment("获取list的长度")
	@Example("${listVar.length()}")
	public static int length(List<?> list){
		return list.size();
	}
	
	@Comment("将list拼接起来")
	@Example("${listVar.join()}")
	public static String join(List<?> list){
		return StringUtils.join(list.toArray());
	}
	
	@Comment("将list用separator拼接起来")
	@Example("${listVar.join('-')}")
	public static String join(List<?> list,String separator){
		return StringUtils.join(list.toArray(),separator);
	}
	
}
