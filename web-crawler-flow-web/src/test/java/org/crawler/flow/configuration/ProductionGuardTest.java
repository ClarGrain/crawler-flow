package org.crawler.flow.configuration;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ProductionGuardTest {
    static final String EXPORT="X".repeat(32),CREDENTIAL="Y".repeat(32);
    @Test void secureProductionSettingsAccepted(){
        assertDoesNotThrow(()->AuthInitializer.validateProduction(true,true,false,"correct-db-password",EXPORT,CREDENTIAL));
        assertDoesNotThrow(()->AuthInitializer.requireAdminPassword("correct-admin-password"));
    }
    @Test void productionRejectsDemoSecretsAndDisabledAuth(){
        assertThrows(IllegalStateException.class,()->AuthInitializer.validateProduction(false,true,false,"correct-db-password",EXPORT,CREDENTIAL));
        assertThrows(IllegalStateException.class,()->AuthInitializer.validateProduction(true,false,false,"correct-db-password",EXPORT,CREDENTIAL));
        assertThrows(IllegalStateException.class,()->AuthInitializer.validateProduction(true,true,true,"correct-db-password",EXPORT,CREDENTIAL));
        assertThrows(IllegalStateException.class,()->AuthInitializer.validateProduction(true,true,false,"crawlerflow",EXPORT,CREDENTIAL));
        assertThrows(IllegalStateException.class,()->AuthInitializer.validateProduction(true,true,false,"correct-db-password","web-crawler-flow-change-me",CREDENTIAL));
        assertThrows(IllegalStateException.class,()->AuthInitializer.validateProduction(true,true,false,"correct-db-password",EXPORT,EXPORT));
        assertThrows(IllegalStateException.class,()->AuthInitializer.requireAdminPassword("admin123"));
    }
}
