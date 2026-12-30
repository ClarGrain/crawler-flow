package com.crawler.flow.core.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

/**
 * CI 真实外网采集验证（仅 GitHub Actions build job 经 ci-mysql-verify profile
 * 的 exec 执行触发，本地 mvn package 不跑）：
 *  1) GET https://example.com 校验 200 且正文含 "Example Domain"；
 *  2) POST 北京新发地菜价接口（与种子流程同参数，日期取近 7 天）校验返回
 *     JSON 结构含 list 字段（节假日 list 可为空，只验结构合法）。
 * 外网不可控（目标站限流/机房 IP 被挡/节假日无数据），任一失败只发
 * GitHub 注解 ::warning:: 且退出码恒为 0，不使 CI 变红；成功发 ::notice::。
 */
public class CiExternalVerifyMain {

	static final String EXAMPLE_URL = "https://example.com";
	static final String XINFADI_URL = "http://www.xinfadi.com.cn/getPriceData.html";
	static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy/MM/dd");

	public static void main(String[] args) {
		int ok = 0;
		ok += checkExample() ? 1 : 0;
		ok += checkXinfadi() ? 1 : 0;
		System.out.println("==== CiExternalVerifyMain SUMMARY ok=" + ok + "/2"
				+ "（外网验证失败不使 CI 变红）");
		// 外网不可控：恒退出 0，成败只看 ::notice::/::warning:: 注解
		System.exit(0);
	}

	static boolean checkExample() {
		try {
			HttpResponse<String> r = client().send(
					HttpRequest.newBuilder(URI.create(EXAMPLE_URL))
							.timeout(Duration.ofSeconds(20))
							.header("User-Agent", "CrawlerFlow-CI-Verify")
							.GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			boolean pass = r.statusCode() == 200 && r.body() != null
					&& r.body().contains("Example Domain");
			report("example.com", pass,
					"status=" + r.statusCode() + " bytes="
							+ (r.body() == null ? 0 : r.body().length()));
			return pass;
		} catch (Exception e) {
			report("example.com", false, String.valueOf(e));
			return false;
		}
	}

	static boolean checkXinfadi() {
		LocalDate today = LocalDate.now();
		String form = "limit=5&current=1&prodPcatid=1186"
				+ "&pubDateStartTime=" + encode(today.minusDays(7).format(DAY))
				+ "&pubDateEndTime=" + encode(today.format(DAY));
		try {
			HttpResponse<String> r = client().send(
					HttpRequest.newBuilder(URI.create(XINFADI_URL))
							.timeout(Duration.ofSeconds(30))
							.header("Content-Type", "application/x-www-form-urlencoded")
							.header("User-Agent", "CrawlerFlow-CI-Verify")
							.POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (r.statusCode() != 200) {
				report("xinfadi", false, "status=" + r.statusCode()
						+ " body=" + abbreviate(r.body()));
				return false;
			}
			JSONObject root = JSON.parseObject(r.body());
			if (root == null || !root.containsKey("list")) {
				report("xinfadi", false, "JSON 无 list 字段，body=" + abbreviate(r.body()));
				return false;
			}
			Object list = root.get("list");
			if (list != null && !(list instanceof JSONArray)) {
				report("xinfadi", false, "list 非数组，type=" + list.getClass().getSimpleName());
				return false;
			}
			int rows = list == null ? 0 : ((JSONArray) list).size();
			// 节假日可能 0 行：结构合法即通过，行数只记录
			report("xinfadi", true, "status=200 listRows=" + rows
					+ " range=" + today.minusDays(7).format(DAY) + ".." + today.format(DAY));
			return true;
		} catch (Exception e) {
			report("xinfadi", false, String.valueOf(e));
			return false;
		}
	}

	private static HttpClient client() {
		return HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(10))
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	private static String abbreviate(String body) {
		if (body == null) {
			return "";
		}
		String flat = body.replaceAll("\\s+", " ").trim();
		return flat.length() <= 200 ? flat : flat.substring(0, 200) + "…";
	}

	/** 成功 ::notice::、失败 ::warning::（GitHub 注解转义 %/CR/LF）。 */
	static void report(String name, boolean pass, String detail) {
		String line = "CiExternalVerifyMain " + name + " " + (pass ? "OK" : "FAILED")
				+ " | " + detail;
		System.out.println((pass ? "[PASS] " : "[WARN] ") + line);
		System.out.println((pass ? "::notice::" : "::warning::")
				+ line.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"));
	}
}
