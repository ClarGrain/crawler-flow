package com.crawler.flow.core.http;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * SSRF / 滥用护栏：对外发起 HTTP 请求前校验目标 URL。
 *
 * 规则（默认开启，fail-closed）：
 *   - 只允许 http / https，host 必须非空；
 *   - localhost（含子域、尾随点）、*.local、*.internal 直接拦截；
 *   - 解析 DNS 后所有 IP 必须是公网地址，任一为 loopback / 私网 / link-local
 *     （含云元数据 169.254.169.254）/ multicast / 未指定 / 保留 / 文档 / CGNAT
 *     等非公网段即拦截；DNS 解析失败同样拦截（抛 IllegalArgumentException）；
 *   - 数字编码 IP（十进制整数 2130706433、十六进制 0x7f000001、八进制
 *     0177.0.0.1、inet_aton 短写 127.1 等浏览器会解释的形式）按解码后的
 *     IPv4 校验，避免绕过。
 *
 * 私有化 / 内网部署确需访问内网目标时，显式打开开关放行私网校验
 * （scheme / host 合法性仍校验）：系统属性 crawler.ssrf.allow-private=true
 * 或环境变量 GF_SSRF_ALLOW_PRIVATE=true。系统属性已设置时以其为准
 * （设为 false 可覆盖环境变量，便于测试）。
 *
 * 已知边界：本校验在请求前做 DNS 解析，连接时客户端会再次解析，存在
 * DNS rebinding 的 TOCTOU 窗口；彻底防御需在连接层钉住已校验 IP。
 * 重定向目标需调用方另行校验（core.io.HttpRequest 的手动重定向已接入）。
 */
public final class UrlGuard {

	public static final String ALLOW_PRIVATE_PROPERTY = "crawler.ssrf.allow-private";
	public static final String ALLOW_PRIVATE_ENV = "GF_SSRF_ALLOW_PRIVATE";

	private UrlGuard() {
	}

	/** 校验不通过抛 IllegalArgumentException（消息含原因与目标 host）。 */
	public static void assertPublicUrl(String url) {
		if (url == null || url.isBlank()) {
			throw new IllegalArgumentException("SSRF 护栏：URL 为空");
		}
		URI uri;
		try {
			uri = new URI(url.trim());
		} catch (URISyntaxException e) {
			throw new IllegalArgumentException("SSRF 护栏：URL 不合法: " + url, e);
		}
		String scheme = uri.getScheme();
		if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
			throw new IllegalArgumentException("SSRF 护栏：只允许 http/https，拒绝 scheme="
					+ scheme + "，url=" + url);
		}
		String host = uri.getHost();
		if (host == null || host.isBlank()) {
			throw new IllegalArgumentException("SSRF 护栏：URL host 为空，url=" + url);
		}
		host = normalizeHost(host);
		if (allowPrivate()) {
			return;
		}
		if (isBlockedName(host)) {
			throw new IllegalArgumentException("SSRF 护栏：拒绝内网主机名 " + host + "，url=" + url);
		}
		// 数字编码 IPv4：浏览器（Playwright/Chromium）会按 inet_aton 语义解释，
		// Java DNS 不会，故先自行解码校验；形似数字 IP 但不合法的直接拒绝。
		byte[] numeric = parseNumericIpv4(host);
		if (numeric != null) {
			if (isPrivateIpv4(numeric)) {
				throw blocked(host, url);
			}
			return;
		}
		InetAddress[] addresses;
		try {
			addresses = InetAddress.getAllByName(host);
		} catch (UnknownHostException e) {
			throw new IllegalArgumentException("SSRF 护栏：DNS 解析失败，拒绝请求 host="
					+ host + "，url=" + url, e);
		}
		if (addresses.length == 0) {
			throw new IllegalArgumentException("SSRF 护栏：DNS 无解析结果，拒绝请求 host="
					+ host + "，url=" + url);
		}
		for (InetAddress address : addresses) {
			if (isPrivateIp(address)) {
				throw blocked(host + " -> " + address.getHostAddress(), url);
			}
		}
	}

	private static IllegalArgumentException blocked(String target, String url) {
		return new IllegalArgumentException("SSRF 护栏：拒绝非公网地址 " + target
				+ "，url=" + url + "（内网部署确需放行请设置 "
				+ ALLOW_PRIVATE_PROPERTY + "=true）");
	}

	/** 是否放行私网：系统属性优先于环境变量；值 true/1/yes（不分大小写）为开。 */
	public static boolean allowPrivate() {
		String property = System.getProperty(ALLOW_PRIVATE_PROPERTY);
		if (property != null && !property.isBlank()) {
			return isTrue(property);
		}
		return isTrue(System.getenv(ALLOW_PRIVATE_ENV));
	}

	private static boolean isTrue(String value) {
		if (value == null) {
			return false;
		}
		String v = value.trim().toLowerCase(Locale.ROOT);
		return v.equals("true") || v.equals("1") || v.equals("yes");
	}

	private static String normalizeHost(String host) {
		String h = host.trim().toLowerCase(Locale.ROOT);
		if (h.startsWith("[") && h.endsWith("]")) {
			h = h.substring(1, h.length() - 1);
		}
		while (h.endsWith(".")) {
			h = h.substring(0, h.length() - 1);
		}
		return h;
	}

	private static boolean isBlockedName(String host) {
		return host.equals("localhost") || host.endsWith(".localhost")
				|| host.endsWith(".local") || host.endsWith(".internal");
	}

	/**
	 * 是否非公网地址（loopback / 私网 / link-local / multicast / 未指定 /
	 * 保留 / 文档 / CGNAT / 基准测试等）。null 按非公网处理（fail-closed）。
	 */
	public static boolean isPrivateIp(InetAddress address) {
		if (address == null) {
			return true;
		}
		if (address.isAnyLocalAddress() || address.isLoopbackAddress()
				|| address.isLinkLocalAddress() || address.isSiteLocalAddress()
				|| address.isMulticastAddress()) {
			return true;
		}
		byte[] bytes = address.getAddress();
		if (bytes.length == 4) {
			return isPrivateIpv4(bytes);
		}
		if (bytes.length == 16) {
			return isPrivateIpv6(bytes);
		}
		return true;
	}

	private static boolean isPrivateIpv4(byte[] b) {
		int a = b[0] & 0xFF;
		int c = b[1] & 0xFF;
		int d = b[2] & 0xFF;
		if (a == 0) {
			return true; // 0.0.0.0/8 本机网络（含 0.0.0.0）
		}
		if (a == 10 || a == 127) {
			return true; // 私网 / loopback
		}
		if (a == 100 && c >= 64 && c <= 127) {
			return true; // 100.64.0.0/10 CGNAT
		}
		if (a == 169 && c == 254) {
			return true; // link-local，含云元数据 169.254.169.254
		}
		if (a == 172 && c >= 16 && c <= 31) {
			return true; // 172.16.0.0/12 私网
		}
		if (a == 192 && c == 0 && d == 0) {
			return true; // 192.0.0.0/24 IETF 协议分配
		}
		if (a == 192 && c == 0 && d == 2) {
			return true; // TEST-NET-1 文档段
		}
		if (a == 192 && c == 88 && d == 99) {
			return true; // 192.88.99.0/24 已废弃 6to4 中继保留
		}
		if (a == 192 && c == 168) {
			return true; // 私网
		}
		if (a == 198 && (c == 18 || c == 19)) {
			return true; // 198.18.0.0/15 基准测试
		}
		if (a == 198 && c == 51 && d == 100) {
			return true; // TEST-NET-2
		}
		if (a == 203 && c == 0 && d == 113) {
			return true; // TEST-NET-3
		}
		return a >= 224; // 224.0.0.0/4 multicast + 240.0.0.0/4 保留（含广播）
	}

	private static boolean isPrivateIpv6(byte[] b) {
		int first = b[0] & 0xFF;
		// ::/128 未指定、::1/128 loopback（isAnyLocal/isLoopback 已覆盖，兜底）
		boolean headZero = true;
		for (int i = 0; i < 15; i++) {
			if (b[i] != 0) {
				headZero = false;
				break;
			}
		}
		if (headZero && (b[15] == 0 || b[15] == 1)) {
			return true;
		}
		// ::ffff:a.b.c.d IPv4-mapped：按内嵌 IPv4 判定
		boolean mapped = b[10] == (byte) 0xFF && b[11] == (byte) 0xFF;
		for (int i = 0; i < 10 && mapped; i++) {
			mapped = b[i] == 0;
		}
		if (mapped) {
			return isPrivateIpv4(new byte[] { b[12], b[13], b[14], b[15] });
		}
		// 64:ff9b::/96 与 64:ff9b:1::/48 NAT64：按内嵌 IPv4 判定
		if (first == 0x00 && (b[1] & 0xFF) == 0x64 && (b[2] & 0xFF) == 0xFF
				&& (b[3] & 0xFF) == 0x9B) {
			return isPrivateIpv4(new byte[] { b[12], b[13], b[14], b[15] });
		}
		if (first == 0x01 && (b[1] & 0xFF) == 0x00) {
			return true; // 0100::/16，含 100::/64 丢弃段（其余未分配）
		}
		if ((first & 0xFE) == 0xFC) {
			return true; // fc00::/7 唯一本地
		}
		if (first == 0xFE && ((b[1] & 0xFF) & 0xC0) == 0x80) {
			return true; // fe80::/10 link-local
		}
		if (first == 0xFE && ((b[1] & 0xFF) & 0xC0) == 0xC0) {
			return true; // fec0::/10 已废弃 site-local
		}
		if (first == 0xFF) {
			return true; // ff00::/8 multicast
		}
		// 2001:db8::/32 文档段；2001:2::/48 基准；2001:20::/28 ORCHIDv2
		if (first == 0x20 && (b[1] & 0xFF) == 0x01) {
			int third = b[2] & 0xFF;
			if (third == 0x0D && (b[3] & 0xFF) == 0xB8) {
				return true;
			}
			if (third == 0x00 && (b[3] & 0xFF) == 0x02) {
				return true;
			}
			if (third == 0x00 && (b[3] & 0xFF) == 0x00) {
				return true; // 2001::/32 Teredo 隧道
			}
			if (third == 0x00 && ((b[3] & 0xFF) & 0xF0) == 0x20) {
				return true;
			}
		}
		// 2002::/16 6to4：按内嵌 IPv4（第 3-6 字节）判定
		if (first == 0x20 && (b[1] & 0xFF) == 0x02) {
			return isPrivateIpv4(new byte[] { b[2], b[3], b[4], b[5] });
		}
		return false;
	}

	/**
	 * 解析数字编码 IPv4（inet_aton 语义：1-4 段，段可十进制/八进制 0 前缀/
	 * 十六进制 0x 前缀，末段填充剩余字节）。host 不是纯数字形式返回 null
	 * （交 DNS）；形似数字 IP 但段数/范围不合法抛 IllegalArgumentException。
	 */
	private static byte[] parseNumericIpv4(String host) {
		if (host.indexOf(':') >= 0) {
			return null; // IPv6 字面量交 InetAddress
		}
		String[] parts = host.split("\\.", -1);
		long[] values = new long[parts.length];
		for (int i = 0; i < parts.length; i++) {
			Long value = parseNumericPart(parts[i]);
			if (value == null) {
				return null; // 含非数字段，是普通主机名
			}
			values[i] = value;
		}
		if (parts.length > 4) {
			throw new IllegalArgumentException("SSRF 护栏：数字 IP 段数不合法 host=" + host);
		}
		// 前 n-1 段各占 1 字节，末段占剩余字节
		int lastBytes = 4 - (parts.length - 1);
		for (int i = 0; i < parts.length - 1; i++) {
			if (values[i] > 0xFF) {
				throw new IllegalArgumentException("SSRF 护栏：数字 IP 段超范围 host=" + host);
			}
		}
		long lastMax = (1L << (8 * lastBytes)) - 1;
		if (values[parts.length - 1] > lastMax) {
			throw new IllegalArgumentException("SSRF 护栏：数字 IP 段超范围 host=" + host);
		}
		byte[] bytes = new byte[4];
		for (int i = 0; i < parts.length - 1; i++) {
			bytes[i] = (byte) values[i];
		}
		long last = values[parts.length - 1];
		for (int i = 3; i >= parts.length - 1; i--) {
			bytes[i] = (byte) (last & 0xFF);
			last >>= 8;
		}
		return bytes;
	}

	private static Long parseNumericPart(String part) {
		if (part.isEmpty()) {
			return null;
		}
		try {
			if (part.startsWith("0x") || part.startsWith("0X")) {
				String hex = part.substring(2);
				if (hex.isEmpty() || !hex.chars().allMatch(
						ch -> Character.digit(ch, 16) >= 0)) {
					return null;
				}
				return Long.parseLong(hex, 16);
			}
			if (!part.chars().allMatch(Character::isDigit)) {
				return null;
			}
			if (part.length() > 1 && part.startsWith("0")) {
				// 八进制：含 8/9 时 inet_aton 视为非法，fail-closed 交上层拒绝
				if (part.chars().anyMatch(ch -> ch == '8' || ch == '9')) {
					throw new IllegalArgumentException(
							"SSRF 护栏：数字 IP 八进制段不合法 part=" + part);
				}
				return Long.parseLong(part, 8);
			}
			return Long.parseLong(part, 10);
		} catch (NumberFormatException e) {
			// 纯数字但溢出 long：形似数字 IP，拒绝而非交 DNS
			throw new IllegalArgumentException("SSRF 护栏：数字 IP 超范围 part=" + part, e);
		}
	}
}
