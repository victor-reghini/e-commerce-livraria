package com.livraria.ecommerce.infrastructure.adapters.in.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trava contra rota nova sem permissão: toda rota precisa de {@code @PreAuthorize} (no método ou na classe) ou estar na
 * lista abaixo, que deve ser alterada só de forma consciente.
 */
@DisplayName("Permissões da API: nenhuma rota sem regra de acesso explícita")
class ApiPermissionsTest {

    /** Públicas, ou de qualquer usuário logado com verificação de dono dentro do método. */
    private static final Set<String> WITHOUT_PRE_AUTHORIZE = Set.of(
            "AuthController.*", "DocumentationController.*", "HealthCheckController.*", "StorefrontController.*",
            "PaymentWebhookController.*",
            // Página do comprador, sem login: o acesso é pelo token do link, conferido pelo hash dentro do método
            "StoreBudgetController.view", "StoreBudgetController.approve", "StoreBudgetController.reject",
            "EcommerceController.getCart", "EcommerceController.addItemToCart", "EcommerceController.updateCartItem",
            "EcommerceController.removeCartItem", "EcommerceController.clearCart", "EcommerceController.calculateShipping",
            "EcommerceController.checkout",
            "EcommerceController.listOrders", "EcommerceController.getOrder", "EcommerceController.cancelOrder",
            "ProductController.getProductById", "ProductController.getProductBySlug", "ProductController.searchProducts",
            "ProductController.getSkuById", "ProductController.getSkuByBarcode", "ProductController.getSkuByIsbn",
            "TaxonomyController.listCategories", "TaxonomyController.listAuthors", "TaxonomyController.listPublishers",
            "UserController.getCurrentUser");

    @Test
    @DisplayName("Toda rota tem @PreAuthorize ou é uma exceção conhecida")
    void everyRouteHasAnExplicitRule() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<String> unprotected = new TreeSet<>();
        int routes = 0;
        for (var bean : scanner.findCandidateComponents("com.livraria.ecommerce")) {
            Class<?> type = Class.forName(bean.getBeanClassName());
            if (type.getEnclosingClass() != null) {
                continue; // controllers falsos declarados dentro de outros testes
            }
            for (Method method : type.getDeclaredMethods()) {
                if (!AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) {
                    continue;
                }
                routes++;
                boolean guarded = method.isAnnotationPresent(PreAuthorize.class) || type.isAnnotationPresent(PreAuthorize.class);
                if (!guarded && !WITHOUT_PRE_AUTHORIZE.contains(type.getSimpleName() + ".*")
                        && !WITHOUT_PRE_AUTHORIZE.contains(type.getSimpleName() + "." + method.getName())) {
                    unprotected.add(type.getSimpleName() + "." + method.getName());
                }
            }
        }
        assertThat(routes).isGreaterThan(80);
        assertThat(unprotected).isEmpty();
    }
}
