package com.ledgerwallet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Enforces the application's package boundaries and separation from HTTP and SQL (NFR-MNT-1). */
class ArchitectureTest {

  private static final String API = "com.ledgerwallet.api..";
  private static final String SERVICE = "com.ledgerwallet.service..";
  private static final String DOMAIN = "com.ledgerwallet.domain..";
  private static final String REPOSITORY = "com.ledgerwallet.repository..";
  private static final String CONFIG = "com.ledgerwallet.config..";

  @Test
  void applicationDependenciesFollowTheLayers() {
    var production =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.ledgerwallet");

    noClasses()
        .that()
        .resideInAPackage(API)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            REPOSITORY,
            CONFIG,
            "java.sql..",
            "javax.sql..",
            "org.springframework.jdbc..",
            "org.postgresql..")
        .allowEmptyShould(true)
        .check(production);
    noClasses()
        .that()
        .resideInAPackage(SERVICE)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            API,
            CONFIG,
            "jakarta.servlet..",
            "org.springframework.http..",
            "org.springframework.web..",
            "java.sql..",
            "javax.sql..",
            "org.springframework.jdbc..",
            "org.postgresql..")
        .allowEmptyShould(true)
        .check(production);
    noClasses()
        .that()
        .resideInAPackage(REPOSITORY)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(API, SERVICE, CONFIG)
        .allowEmptyShould(true)
        .check(production);
    classes()
        .that()
        .resideInAPackage(DOMAIN)
        .should()
        .onlyDependOnClassesThat()
        // JCA's javax.crypto classes are part of the JDK's java.base module.
        .resideInAnyPackage(DOMAIN, "java..", "javax.crypto..")
        .check(production);
    noClasses()
        .that()
        .resideInAPackage(DOMAIN)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("java.sql..", "java.net.http..")
        .check(production);
  }
}
