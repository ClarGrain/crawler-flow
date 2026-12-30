package com.crawler.flow.core.http;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SSRF 护栏测试：全部用 IP 字面量 / 保留名，不依赖外网 DNS
 * （DNS 失败用例用 .invalid 保留域）。每例显式关 allow-private，
 * 不受运行环境 GF_SSRF_ALLOW_PRIVATE 影响。
 */
class UrlGuardTest {

	private String previous;

	@BeforeEach
	void disableAllowPrivate() {
		previous = System.getProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY);
		System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, "false");
	}

	@AfterEach
	void restoreAllowPrivate() {
		if (previous == null) {
			System.clearProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY);
		} else {
			System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, previous);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"http://127.0.0.1/",
			"http://127.0.0.1:8080/admin",
			"http://10.0.0.1/",
			"http://192.168.1.1/",
			"http://172.16.0.1/",
			"http://172.31.255.255/",
			"http://169.254.169.254/latest/meta-data/",
			"http://0.0.0.0/",
			"http://100.64.0.1/",
			"http://[::1]/",
			"http://[fe80::1]/",
			"http://[fd00::1]/",
			"http://[::ffff:127.0.0.1]/",
			"http://localhost/",
			"http://localhost:9000/",
			"http://foo.localhost/",
			"http://printer.local/",
			"http://svc.internal/",
			"http://metadata.google.internal/",
			// 数字编码 IP（浏览器 inet_aton 语义）
			"http://2130706433/",
			"http://0x7f000001/",
			"http://0177.0.0.1/",
			"http://127.1/",
			// scheme / host 合法性
			"ftp://8.8.8.8/",
			"file:///etc/passwd",
			"gopher://8.8.8.8/",
			"8.8.8.8/no-scheme",
			"http:///no-host",
			"",
			"   "
	})
	void blocksNonPublicAndInvalidUrls(String url) {
		assertThrows(IllegalArgumentException.class, () -> UrlGuard.assertPublicUrl(url), url);
	}

	@Test
	void blocksNullUrl() {
		assertThrows(IllegalArgumentException.class, () -> UrlGuard.assertPublicUrl(null));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"http://8.8.8.8/",
			"https://8.8.4.4:8443/path?q=1",
			"http://1.1.1.1/",
			"http://[2606:4700:4700::1111]/"
	})
	void allowsPublicIpLiterals(String url) {
		assertDoesNotThrow(() -> UrlGuard.assertPublicUrl(url), url);
	}

	@Test
	void dnsFailureIsBlocked() {
		assertThrows(IllegalArgumentException.class,
				() -> UrlGuard.assertPublicUrl("http://nonexistent.invalid/"));
	}

	@Test
	void allowPrivateSwitchPermitsPrivateTargetsButNotBadScheme() {
		System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, "true");
		assertTrue(UrlGuard.allowPrivate());
		assertDoesNotThrow(() -> UrlGuard.assertPublicUrl("http://127.0.0.1:8080/"));
		assertDoesNotThrow(() -> UrlGuard.assertPublicUrl("http://localhost/"));
		assertDoesNotThrow(() -> UrlGuard.assertPublicUrl("http://169.254.169.254/"));
		assertThrows(IllegalArgumentException.class,
				() -> UrlGuard.assertPublicUrl("ftp://127.0.0.1/"));
	}

	@Test
	void isPrivateIpClassifiesRanges() throws UnknownHostException {
		for (String ip : new String[] { "127.0.0.1", "10.1.2.3", "192.168.0.1",
				"172.16.5.4", "169.254.169.254", "0.0.0.0", "100.100.0.1",
				"198.18.0.1", "224.0.0.1", "255.255.255.255", "::1", "fe80::1",
				"fc00::1", "fd12::1", "ff02::1", "::" }) {
			assertTrue(UrlGuard.isPrivateIp(InetAddress.getByName(ip)), ip);
		}
		for (String ip : new String[] { "8.8.8.8", "1.1.1.1", "172.32.0.1",
				"192.169.0.1", "2606:4700:4700::1111" }) {
			assertFalse(UrlGuard.isPrivateIp(InetAddress.getByName(ip)), ip);
		}
		assertTrue(UrlGuard.isPrivateIp(null));
	}
}
