package com.gkvideos;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

class ArchitectureTests {

	private final JavaClasses classes = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("com.gkvideos");

	@Test
	void coreDoesNotDependOnOptionalModules() {
		noClasses().that().resideOutsideOfPackages("com.gkvideos.map..", "com.gkvideos.commons..")
			.should().dependOnClassesThat().resideInAnyPackage("com.gkvideos.map..", "com.gkvideos.commons..")
			.because("optional modules plug into the core through TimelineEnricher and VisualProvider")
			.check(classes);
	}

	@Test
	void optionalModulesDoNotDependOnEachOther() {
		noClasses().that().resideInAPackage("com.gkvideos.map..")
			.should().dependOnClassesThat().resideInAPackage("com.gkvideos.commons..")
			.check(classes);
		noClasses().that().resideInAPackage("com.gkvideos.commons..")
			.should().dependOnClassesThat().resideInAPackage("com.gkvideos.map..")
			.check(classes);
	}

}
