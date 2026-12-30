package com.crawler.flow.core.executor.function;

import java.util.ArrayList;
import java.util.List;

import com.crawler.flow.annotation.Comment;
import com.crawler.flow.annotation.Example;
import com.crawler.flow.executor.FunctionExecutor;
import org.springframework.stereotype.Component;

/**
 * List 工具类 防止NPE 添加了类似python的split()方法 
 * @author Administrator
 *
 */
@Component
public class ListFunctionExecutor implements FunctionExecutor{
	
	@Override
	public String getFunctionPrefix() {
		return "list";
	}

	/** 将等长字段列合并为完整行，先校验所有列，避免限量掩盖缺失字段。 */
	@Comment("合并等长字段列，数量不一致时提示使用行容器")
	public static List<java.util.Map<String, Object>> rows(List<String> names, List<List<?>> columns, int limit) {
		if (limit < 0) throw new IllegalArgumentException("行数上限不得为负数");
		if (names == null || names.isEmpty() || columns == null || names.size() != columns.size())
			throw new IllegalArgumentException("字段定义和字段列数量不一致");
		int size = columns.get(0) == null ? 0 : columns.get(0).size();
		for (int i = 0; i < columns.size(); i++) {
			if (columns.get(i) == null || columns.get(i).size() != size)
				throw new IllegalArgumentException("字段匹配数量不一致（" + names.get(i)
						+ "），请指定行选择器，使用按行提取以保留缺失字段");
		}
		int count = limit > 0 ? Math.min(limit, size) : size;
		List<java.util.Map<String, Object>> rows = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
			for (int j = 0; j < names.size(); j++) row.put(names.get(j), columns.get(j).get(i));
			rows.add(row);
		}
		return rows;
	}

	@Comment("获取list的长度")
	@Example("${list.length(listVar)}")
	public static int length(List<?> list){
		return list != null ? list.size() : 0;
	}
	
	/**
	 * 
	 * @param list 原List
	 * @param len 按多长进行分割
	 * @return List<List<?>> 分割后的数组
	 */
	@Comment("分割List")
	@Example("${list.split(listVar,10)}")
	public static List<List<?>> split(List<?> list,int len){
		List<List<?>> result = new ArrayList<>();
		if (list == null || list.size() == 0 || len < 1) {
			return result;
		}
		int size = list.size();
		int count = (size + len - 1) / len;
		for (int i = 0; i < count; i++) {
			List<?> subList = list.subList(i * len, ((i + 1) * len > size ? size : len * (i + 1)));
			result.add(subList);
		}
		return result;
	}
	
	@Comment("截取List")
	@Example("${list.sublist(listVar,fromIndex,toIndex)}")
	public static List<?> sublist(List<?> list,int fromIndex,int toIndex){
		return list!= null ? list.subList(fromIndex, toIndex) : new ArrayList<>();
	}
		
}
