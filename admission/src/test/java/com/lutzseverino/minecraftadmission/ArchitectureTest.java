package com.lutzseverino.minecraftadmission;

import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(
    packages = "com.lutzseverino.minecraftadmission",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
  @ArchTest
  static final ArchRule ONLY_LOGIN_CAN_CONSUME =
      methods()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage("..application..")
          .and()
          .haveName("login")
          .should()
          .onlyBeCalled()
          .byMethodsThat(name("login"));

  @ArchTest
  static final ArchRule DOMAIN_IS_INWARD_ONLY =
      noClasses()
          .that()
          .resideInAPackage("..domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "..application..",
              "..config..",
              "..infrastructure..",
              "..platform..",
              "..bootstrap..");

  @ArchTest
  static final ArchRule APPLICATION_OWNS_PORTS =
      noClasses()
          .that()
          .resideInAPackage("..application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..config..", "..infrastructure..", "..platform..", "..bootstrap..");

  @ArchTest
  static final ArchRule ADAPTERS_DO_NOT_DEPEND_ON_BOOTSTRAP =
      noClasses()
          .that()
          .resideInAnyPackage("..infrastructure..", "..platform..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..bootstrap..");

  @ArchTest
  static final ArchRule PAPER_IS_ONLY_AT_PLATFORM_AND_BOOTSTRAP =
      noClasses()
          .that()
          .resideOutsideOfPackages("..platform.bukkit..", "..bootstrap..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "org.bukkit..", "io.papermc..", "com.destroystokyo.paper..", "net.kyori..");

  @ArchTest
  static final ArchRule AUTHME_HAS_NO_LINK_TIME_DEPENDENCY =
      noClasses().should().dependOnClassesThat().resideInAPackage("fr.xephi.authme..");

  @ArchTest
  static final ArchRule JSON_STAYS_IN_INFRASTRUCTURE =
      noClasses()
          .that()
          .resideOutsideOfPackage("..infrastructure..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("com.fasterxml.jackson..");

  @ArchTest
  static final ArchRule PLATFORM_DOES_NOT_DEPEND_ON_INFRASTRUCTURE =
      noClasses()
          .that()
          .resideInAPackage("..platform..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..infrastructure..");
}
