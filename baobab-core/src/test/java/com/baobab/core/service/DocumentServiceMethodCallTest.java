package com.baobab.core.service;

import com.baobab.core.controller.BaobabActions;
import com.baobab.core.controller.BaobabMethod;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabPersistenceException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class DocumentServiceMethodCallTest {

    private final ReceiptService service = new ReceiptService(mock(BaobabDB.class), mock(BResourceRegistry.class));

    @Test
    void returnsTheMethodResult() {
        assertThat(service.callWhitelistedMethod("receive", new Receipt(), Map.of("count", 3)))
                .isEqualTo(Map.of("received", 3));
    }

    @Test
    void keepsAValidationMessageForTheCaller() {
        assertThatThrownBy(() -> service.callWhitelistedMethod("refuse", new Receipt(), Map.of()))
                .isExactlyInstanceOf(BaobabValidationException.class)
                .hasMessage("Item A100 is not in stock.");
    }

    @Test
    void keepsAPermissionRefusalForTheCaller() {
        assertThatThrownBy(() -> service.callWhitelistedMethod("forbid", new Receipt(), Map.of()))
                .isExactlyInstanceOf(BaobabPermissionDeniedException.class);
    }

    @Test
    void wrapsACheckedFailure() {
        assertThatThrownBy(() -> service.callWhitelistedMethod("breakIo", new Receipt(), Map.of()))
                .isExactlyInstanceOf(BaobabPersistenceException.class)
                .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void runsInOneTransaction() throws NoSuchMethodException {
        assertThat(DocumentService.class.getMethod("callWhitelistedMethod", String.class, BaobabDocument.class, Map.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void declaresTheActionsItsMethodsAskForAndThoseItsServiceNames() {
        assertThat(service.declaredActions("Receipt")).containsExactly("approve", "void_stock");
    }

    static final class Receipt extends BaobabDocument {
    }

    @BaobabActions({"void_stock", "Write"})
    public static final class ReceiptService extends DocumentService<Receipt> {

        ReceiptService(BaobabDB db, BResourceRegistry registry) {
            super(db, registry, Receipt.class);
        }

        @BaobabMethod
        public Map<String, Object> receive(Receipt receipt, Map<String, Object> args) {
            return Map.of("received", args.get("count"));
        }

        @BaobabMethod(permission = "Approve")
        public Map<String, Object> approve(Receipt receipt, Map<String, Object> args) {
            return Map.of();
        }

        @BaobabMethod
        public Map<String, Object> refuse(Receipt receipt, Map<String, Object> args) {
            throw new BaobabValidationException("Item A100 is not in stock.");
        }

        @BaobabMethod
        public Map<String, Object> forbid(Receipt receipt, Map<String, Object> args) {
            throw new BaobabPermissionDeniedException("Not allowed.");
        }

        @BaobabMethod
        public Map<String, Object> breakIo(Receipt receipt, Map<String, Object> args) throws IOException {
            throw new IOException("disk");
        }
    }
}
