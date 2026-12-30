package org.crawler.flow.core.service;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkspacePolicyTest {
    @Test void defaultPermissionsStayWithinEachRole() {
        for(String role:WorkspacePolicy.ROLES){
            assertTrue(WorkspacePolicy.maximum(role).containsAll(WorkspacePolicy.defaults(role)));
        }
        assertTrue(WorkspacePolicy.defaults("viewer").isEmpty());
        assertTrue(WorkspacePolicy.defaults("operator").contains("run"));
        assertFalse(WorkspacePolicy.defaults("operator").contains("edit"));
        assertFalse(WorkspacePolicy.defaults("editor").contains("admin"));
        assertTrue(WorkspacePolicy.defaults("unknown").isEmpty());
    }

    @Test void cannotGrantAdministrativeActionsOrEditToReadOnlyRole(){
        assertThrows(IllegalArgumentException.class,()->WorkspacePolicy.checked("admin",List.of("run")));
        assertThrows(IllegalArgumentException.class,()->WorkspacePolicy.checked("viewer",List.of("edit")));
        assertThrows(IllegalArgumentException.class,()->WorkspacePolicy.checked("operator",List.of("remove")));
        assertThrows(IllegalArgumentException.class,()->WorkspacePolicy.checked("editor",List.of("purge")));
        assertEquals(Set.of("export"),WorkspacePolicy.checked("viewer",List.of("export")));
    }

    @Test void viewingCapturedResponsesRequiresItsOwnGrant(){
        assertTrue(WorkspacePolicy.defaults("admin").contains("trace"));
        assertTrue(WorkspacePolicy.defaults("editor").contains("trace"));
        assertFalse(WorkspacePolicy.defaults("operator").contains("trace"));
        assertEquals(Set.of("trace"), WorkspacePolicy.checked("operator", List.of("trace")));
        assertThrows(IllegalArgumentException.class, () -> WorkspacePolicy.checked("viewer", List.of("trace")));
    }
}
