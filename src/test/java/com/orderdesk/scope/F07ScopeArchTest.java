package com.orderdesk.scope;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.orderdesk.orders.OrderRepository;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Plan case 19 (F07): customer-facing code reads orders only through the scope. U2's orders package
 * (import, admin) is the only other user of {@link OrderRepository}.
 */
class F07ScopeArchTest {

  private static final JavaClasses MAIN =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("com.orderdesk");

  @Test
  void onlyScopeAndOrdersUseTheOrderRepository() {
    noClasses()
        .that()
        .resideOutsideOfPackages("com.orderdesk.scope..", "com.orderdesk.orders..")
        .should()
        .dependOnClassesThat()
        .areAssignableTo(OrderRepository.class)
        .because("customer-facing code must get orders through CustomerScope (F07)")
        .check(MAIN);
  }

  @Test
  void scopeServiceIsTheCustomerFacingReader() {
    classes()
        .that()
        .haveFullyQualifiedName(ScopeService.class.getName())
        .should()
        .dependOnClassesThat()
        .areAssignableTo(OrderRepository.class)
        .check(MAIN);
  }
}
