package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.crawler.flow.core.model.ExecutionOutput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ExecutionOutputWatermarkTest {

	@ParameterizedTest
	@NullSource
	@ValueSource(longs = {0, -1})
	void paginatesAllRowsWithoutSince(Long since) {
		List<ExecutionOutput> stored = new ArrayList<>();
		for (int i = 0; i < 134; i++) {
			stored.add(IncrementalExportTest.row("row-" + i, "execution", i, IncrementalExportTest.T0));
		}
		ExecutionOutputService service = new ExecutionOutputService(IncrementalExportTest.fakeRepository(stored));
		List<String> seen = new ArrayList<>();
		String cursor = null;
		for (int page = 1; page <= 7; page++) {
			Map<String, Object> result = service.query("execution", null, 1, 20, cursor, since,
					IncrementalExportTest.T0 + 10_400);
			assertEquals(134L, result.get("total"));
			assertEquals(page, result.get("page"));
			seen.addAll(IncrementalExportTest.values(result));
			cursor = (String) result.get("nextCursor");
			if (page < 7) {
				assertNotNull(cursor);
				assertNull(result.get("nextWatermark"));
			} else {
				assertNull(cursor);
				assertEquals(IncrementalExportTest.T0 + 10_000, result.get("nextWatermark"));
			}
		}
		assertEquals(stored.stream().map(ExecutionOutput::getId).toList(), seen);
	}

	@Test
	void preservesExistingIncrementalExportProtocol() {
		IncrementalExportTest.main(new String[0]);
	}
}
