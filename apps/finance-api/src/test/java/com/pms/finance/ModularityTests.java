package com.pms.finance;

import com.tngtech.archunit.core.domain.JavaClass;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Module boundaries: no cycles, and no module reaches into another's {@code internal} package.
 * The {@code demo} package (development seed data) is excluded on purpose.
 */
class ModularityTests {

    static final ApplicationModules MODULES = ApplicationModules.of(FinanceApplication.class,
            JavaClass.Predicates.resideInAPackage("com.pms.finance.demo.."));

    @Test
    void modulesRespectTheirBoundaries() {
        MODULES.verify();
    }

    @Test
    void writeModuleDocumentation() {
        new Documenter(MODULES).writeModulesAsPlantUml().writeIndividualModulesAsPlantUml().writeModuleCanvases();
    }
}
