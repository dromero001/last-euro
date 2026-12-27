package io.github.dromero001.lasteuro.service

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import spock.lang.Shared
import spock.lang.Specification

class ArchitectureSpec extends Specification {

    @Shared everything = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages('io.github.dromero001.lasteuro')

    def "the rules know nothing of how they are run"() {
        expect:
        classes().that().resideInAPackage('..core..').should().onlyDependOnClassesThat()
                .resideInAnyPackage('java..', '..lasteuro.core..').check(everything)
    }

    def "only the books talk to the database"() {
        expect:
        noClasses().that().doNotHaveSimpleName('Books').and().resideOutsideOfPackage('..service.db..')
                .should().dependOnClassesThat().resideInAnyPackage('org.jooq..', '..service.db..').check(everything)
    }
}
