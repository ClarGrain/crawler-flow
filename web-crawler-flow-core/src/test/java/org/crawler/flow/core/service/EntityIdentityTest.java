package org.crawler.flow.core.service;

import jakarta.persistence.PrePersist;
import java.util.Arrays;
import org.crawler.flow.core.model.DataSource;
import org.crawler.flow.core.model.CrawlerFlow;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EntityIdentityTest {
    @Test void newEntityIdsFitLegacyColumns() throws Exception {
        for (Object row : new Object[]{new CrawlerFlow(),new DataSource()}) {
            var init=Arrays.stream(row.getClass().getDeclaredMethods()).filter(m->m.isAnnotationPresent(PrePersist.class)).findFirst();
            assertTrue(init.isPresent(),row.getClass().getName());
            var method=init.get();method.setAccessible(true);method.invoke(row);
            var read=row.getClass().getMethod("getId");
            String id=(String)read.invoke(row);
            assertTrue(id.matches("[a-f0-9]{32}"));
            method.invoke(row);
            assertEquals(id,read.invoke(row));
        }
    }
}
