package org.crawler.flow.core.http;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 带 SSRF 护栏的出站 HTTP：初始 URL 与每一跳重定向目标都过
 * {@link UrlGuard#assertPublicUrl}（手动跟随，客户端 Redirect.NEVER），
 * 防公网地址 302 跳内网/云元数据。跨主机重定向剥离敏感头
 * （Authorization/Cookie/Proxy-Authorization/X-Crawler-Signature），
 * 防凭据随重定向泄漏到第三方。301/302/303 的非 GET/HEAD 转 GET 丢 body，
 * 307/308 保留方法与 body，与浏览器/java.net.http NORMAL 语义一致。
 */
public final class GuardedHttp {

	public static final int MAX_REDIRECTS = 10;

	private static final Set<String> SENSITIVE_HEADERS = Set.of(
			"authorization", "cookie", "proxy-authorization", "x-crawler-signature");

	public record Result(int status, String body, String finalUrl,
			Map<String, List<String>> headers) {
	}

	private GuardedHttp() {
	}

	public static Result get(String url, Map<String, String> headers,
			Duration connectTimeout, Duration timeout) throws IOException, InterruptedException {
		return send("GET", url, headers, null, connectTimeout, timeout, null);
	}

	public static Result send(String method, String url, Map<String, String> headers, String body,
			Duration connectTimeout, Duration timeout) throws IOException, InterruptedException {
		return send(method, url, headers, body, connectTimeout, timeout, null);
	}

	/**
	 * @param cancelHookRegistrar 可空：把当前跳 future 的取消动作注册给调用方
	 *        （如执行上下文取消钩子），返回的 AutoCloseable 在结束时关闭。
	 */
	public static Result send(String method, String url, Map<String, String> headers, String body,
			Duration connectTimeout, Duration timeout,
			java.util.function.Function<Runnable, AutoCloseable> cancelHookRegistrar)
			throws IOException, InterruptedException {
		HttpClient client = HttpClient.newBuilder()
				.connectTimeout(connectTimeout == null ? Duration.ofSeconds(5) : connectTimeout)
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();
		String currentMethod = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
		String currentUrl = url;
		String currentBody = body;
		Map<String, String> currentHeaders = new LinkedHashMap<>();
		if (headers != null) {
			currentHeaders.putAll(headers);
		}
		AtomicReference<CompletableFuture<?>> inFlight = new AtomicReference<>();
		AutoCloseable hook = cancelHookRegistrar == null ? null
				: cancelHookRegistrar.apply(() -> {
					CompletableFuture<?> f = inFlight.get();
					if (f != null) {
						f.cancel(true);
					}
				});
		try {
			for (int redirect = 0; ; redirect++) {
				UrlGuard.assertPublicUrl(currentUrl); // 初始与每一跳都校验
				HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(currentUrl.trim()))
						.timeout(timeout == null ? Duration.ofSeconds(10) : timeout);
				currentHeaders.forEach((name, value) -> {
					if (name != null && value != null) {
						builder.header(name, value);
					}
				});
				if ("GET".equals(currentMethod)) {
					builder.GET();
				} else if ("HEAD".equals(currentMethod)) {
					builder.method("HEAD", HttpRequest.BodyPublishers.noBody());
				} else {
					builder.method(currentMethod, currentBody == null
							? HttpRequest.BodyPublishers.noBody()
							: HttpRequest.BodyPublishers.ofString(currentBody, StandardCharsets.UTF_8));
				}
				CompletableFuture<HttpResponse<String>> future = client.sendAsync(builder.build(),
						HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				inFlight.set(future);
				HttpResponse<String> response;
				try {
					response = future.get();
				} catch (ExecutionException e) {
					Throwable cause = e.getCause() == null ? e : e.getCause();
					if (cause instanceof IOException io) {
						throw io;
					}
					if (cause instanceof RuntimeException re) {
						throw re;
					}
					throw new IOException("HTTP 请求失败: " + cause, cause);
				} catch (InterruptedException e) {
					future.cancel(true);
					throw e;
				} finally {
					inFlight.compareAndSet(future, null);
				}
				int status = response.statusCode();
				String location = response.headers().firstValue("Location").orElse(null);
				if (!isRedirect(status) || location == null || location.isBlank()) {
					return new Result(status, response.body() == null ? "" : response.body(),
							currentUrl, response.headers().map());
				}
				if (redirect >= MAX_REDIRECTS) {
					throw new IOException("重定向次数超过 " + MAX_REDIRECTS + ": " + url);
				}
				String nextUrl = URI.create(currentUrl.trim()).resolve(location.trim()).toString();
				if (!sameHost(currentUrl, nextUrl)) {
					currentHeaders.keySet().removeIf(
							name -> SENSITIVE_HEADERS.contains(name.toLowerCase(Locale.ROOT)));
				}
				if (status == 303 || ((status == 301 || status == 302)
						&& !"GET".equals(currentMethod) && !"HEAD".equals(currentMethod))) {
					currentMethod = "GET";
					currentBody = null;
					currentHeaders.keySet().removeIf(name -> name.equalsIgnoreCase("Content-Type")
							|| name.equalsIgnoreCase("Content-Length"));
				}
				currentUrl = nextUrl; // 下一轮循环头过 UrlGuard
			}
		} finally {
			if (hook != null) {
				try {
					hook.close();
				} catch (Exception ignored) {
				}
			}
		}
	}

	static boolean isRedirect(int status) {
		return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
	}

	static boolean sameHost(String a, String b) {
		try {
			String ha = URI.create(a.trim()).getHost();
			String hb = URI.create(b.trim()).getHost();
			return ha != null && hb != null && ha.equalsIgnoreCase(hb);
		} catch (Exception e) {
			return false;
		}
	}

	/** 供只需校验不发送的调用方（如 LLM endpoint 发送前）复用。 */
	public static void assertAllowed(String url) {
		UrlGuard.assertPublicUrl(url);
	}

}
