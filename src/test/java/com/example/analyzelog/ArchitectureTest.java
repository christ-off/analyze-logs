package com.example.analyzelog;

import com.enofex.taikai.Taikai;
import com.enofex.taikai.checks.ForbiddenFilesCheck;
import com.enofex.taikai.checks.RequiredFilesCheck;
import com.enofex.taikai.core.ClassCriteria;
import com.enofex.taikai.spring.BootConfigurer;
import com.tngtech.archunit.core.domain.JavaModifier;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

class ArchitectureTest {

    @Test
    void shouldFulfillConstraints() {
        Taikai.builder()
                .namespace("com.example.analyzelog")
                .failOnEmpty(false)
                .java(java -> java
                        .noUsageOfDeprecatedAPIs()
                        .noUsageOfSystemOutOrErr()
                        .fieldsShouldNotBePublic()
                        .finalClassesShouldNotHaveProtectedMembers()
                        .methodsShouldNotDeclareGenericExceptions()
                        .utilityClassesShouldBeFinalAndHavePrivateConstructor()
                        .serialVersionUIDFieldsShouldBeStaticFinalLong()
                        .classesShouldImplementHashCodeAndEquals()
                        .imports(imports -> imports
                                .shouldNotImport(ClassCriteria.inPackage("..internal.."))
                                .shouldHaveNoCycles())
                        .naming(naming -> naming
                                .packagesShouldMatchDefault()
                                .classesShouldNotMatch(".*Impl")
                                .enumConstantsShouldFollowConventions()
                                .constantsShouldFollowConventions(List.of("serialVersionUID", "log"))
                                .booleanMethodsShouldStartWith(List.of("is", "has", "can", "should", "supports"))
                                .interfacesShouldNotHavePrefixI()))
                .logging(logging -> logging
                        .loggersShouldFollowConventions(Logger.class, "log", List.of(JavaModifier.PRIVATE, JavaModifier.FINAL)))
                .test(test -> test
                        .junit(junit -> junit
                                .classesShouldEndWithTest()
                                .classesShouldBePackagePrivate(ClassCriteria.nameMatching(".*Test"))
                                .classesShouldNotBeAnnotatedWithDisabled()
                                .methodsShouldBePackagePrivate()
                                .methodsShouldNotBeAnnotatedWithDisabled()
                                .methodsShouldContainAssertionsOrVerifications()
                                .nestedClassesShouldBeAnnotatedWithNested()
                                .testsShouldBeExecutable()))
                .spring(spring -> spring
                        .noAutowiredFields()
                        .noInjectionIntoStaticFields()
                        .noSelfInvocationOfProxiedMethods()
                        .boot(BootConfigurer::applicationClassShouldResideInPackage)
                        .configurations(configurations -> configurations
                                .namesShouldEndWithConfiguration())
                        .properties(properties -> properties
                                .namesShouldEndWithProperties()
                                .shouldBeAnnotatedWithConfigurationProperties()
                                .shouldBeRecords())
                        .controllers(controllers -> controllers
                                .namesShouldEndWithController()
                                .shouldBePackagePrivate()
                                .shouldNotDependOnOtherControllers()
                                .shouldNotDependOnRepositories())
                        .services(services -> services
                                .namesShouldEndWithService()
                                .shouldBeAnnotatedWithService()
                                .shouldNotDependOnControllers())
                        .repositories(repositories -> repositories
                                .namesShouldEndWithRepository()
                                .shouldBeAnnotatedWithRepository()
                                .shouldNotDependOnControllers()
                                .shouldNotDependOnServices())
                        .transactional(transactional -> transactional
                                .methodsShouldBePublic()
                                .shouldNotBeSelfInvoked()
                                .shouldNotBeUsedInControllers()))
                .metrics(metrics -> metrics
                        .classesShouldNotExceedMaxInheritanceDepth(3)
                        .classesShouldNotExceedMaxDependencies(25)
                        .methodsShouldNotExceedMaxParameters(7)
                        .packagesShouldNotExceedMaxClasses(30))
                .discoverChecks(checks -> checks
                        .configure(RequiredFilesCheck.class,
                                RequiredFilesCheck.files("README.md", "AGENTS.md"))
                        .configure(ForbiddenFilesCheck.class,
                                ForbiddenFilesCheck.files(
                                        "src/main/**/*.pem", "src/main/**/*.key", "src/main/**/*.p12",
                                        "src/main/**/*.jks", "src/main/**/.env", "**/.env",
                                        "src/main/**/*.class", "src/main/**/*.jar")))
                .build()
                .checkAll();
    }
}