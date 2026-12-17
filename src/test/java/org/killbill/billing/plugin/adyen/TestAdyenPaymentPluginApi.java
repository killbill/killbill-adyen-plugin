/*
 * Copyright 2020-2023 Equinix, Inc
 * Copyright 2014-2023 The Billing Project, LLC
 *
 * The Billing Project licenses this file to you under the Apache License, version 2.0
 * (the "License"); you may not use this file except in compliance with the
 * License.  You may obtain a copy of the License at:
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */

package org.killbill.billing.plugin.adyen;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.killbill.billing.osgi.api.Healthcheck;
import org.killbill.billing.payment.api.Payment;
import org.killbill.billing.payment.api.PaymentApiException;
import org.killbill.billing.payment.api.PaymentMethodPlugin;
import org.killbill.billing.payment.api.PaymentTransaction;
import org.killbill.billing.payment.api.PluginProperty;
import org.killbill.billing.payment.api.TransactionType;
import org.killbill.billing.payment.plugin.api.PaymentMethodInfoPlugin;
import org.killbill.billing.payment.plugin.api.PaymentPluginApiException;
import org.killbill.billing.payment.plugin.api.PaymentPluginStatus;
import org.killbill.billing.payment.plugin.api.PaymentTransactionInfoPlugin;
import org.killbill.billing.plugin.TestUtils;
import org.killbill.billing.plugin.adyen.api.AdyenPaymentMethodInfoPlugin;
import org.killbill.billing.plugin.adyen.api.AdyenPaymentMethodPlugin;
import org.killbill.billing.plugin.adyen.api.ProcessorOutputDTO;
import org.killbill.billing.plugin.adyen.core.AdyenHealthcheck;
import org.killbill.billing.plugin.adyen.dao.gen.tables.records.AdyenPaymentMethodsRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.Assert;
import org.testng.annotations.Test;

import com.google.common.collect.ImmutableList;

public class TestAdyenPaymentPluginApi extends TestBase {

  private static final Logger logger = LoggerFactory.getLogger(TestAdyenPaymentPluginApi.class);
  private String defaultToken = "F8C833979563DDE0008FC110580B69F5";
  private String ccOneTime = "CC_ONE_TIME";
  private String testing = "Testing";
  private String ccRecurring = "CC_RECURRING";

  @Test(groups = "integration")
  public void testCreatePaymentMethod() throws PaymentPluginApiException {
    logger.info("testCreatePaymentMethod");
    final UUID kbAccountId = account.getId();
    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
    final UUID kbPaymentMethodId = UUID.randomUUID();
    AdyenPaymentMethodPlugin AdyenPaymentMethodPlugin =
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, ImmutableList.of());

    adyenPaymentPluginApi.addPaymentMethod(
        kbAccountId,
        kbPaymentMethodId,
        AdyenPaymentMethodPlugin,
        true,
        ImmutableList.of(),
        context);

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 1);
  }

  @Test(groups = "integration")
  public void testDeletePaymentMethod() throws PaymentPluginApiException {
    final UUID kbAccountId = account.getId();

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
    final UUID kbPaymentMethodId = UUID.randomUUID();
    AdyenPaymentMethodPlugin AdyenPaymentMethodPlugin =
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, ImmutableList.of());

    adyenPaymentPluginApi.addPaymentMethod(
        kbAccountId,
        kbPaymentMethodId,
        AdyenPaymentMethodPlugin,
        true,
        ImmutableList.of(),
        context);

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 1);
    adyenPaymentPluginApi.deletePaymentMethod(kbAccountId, kbPaymentMethodId, null, context);
    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
  }

  @Test(groups = "integration")
  public void testSuccessfulAuthVoid() throws PaymentPluginApiException, PaymentApiException {
    final UUID kbAccountId = account.getId();

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
    final UUID kbPaymentMethodId = UUID.randomUUID();
    AdyenPaymentMethodPlugin AdyenPaymentMethodPlugin =
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, ImmutableList.of());

    adyenPaymentPluginApi.addPaymentMethod(
        kbAccountId,
        kbPaymentMethodId,
        AdyenPaymentMethodPlugin,
        true,
        ImmutableList.of(),
        context);

    final Payment payment =
        TestUtils.buildPayment(kbAccountId, kbPaymentMethodId, account.getCurrency(), killbillApi);
    final PaymentTransaction authorizationTransaction =
        TestUtils.buildPaymentTransaction(
            payment, TransactionType.AUTHORIZE, BigDecimal.TEN, payment.getCurrency());
    final PaymentTransaction voidTransaction =
        TestUtils.buildPaymentTransaction(
            payment, TransactionType.VOID, BigDecimal.TEN, payment.getCurrency());

    final PaymentTransactionInfoPlugin authorizationInfoPlugin =
        adyenPaymentPluginApi.authorizePayment(
            kbAccountId,
            payment.getId(),
            authorizationTransaction.getId(),
            kbPaymentMethodId,
            authorizationTransaction.getAmount(),
            authorizationTransaction.getCurrency(),
            ImmutableList.of(),
            context);
    TestUtils.updatePaymentTransaction(authorizationTransaction, authorizationInfoPlugin);
    Assert.assertEquals(authorizationInfoPlugin.getStatus(), PaymentPluginStatus.CANCELED);

    final PaymentTransactionInfoPlugin voidInfoPlugin =
        adyenPaymentPluginApi.voidPayment(
            kbAccountId,
            payment.getId(),
            voidTransaction.getId(),
            kbPaymentMethodId,
            ImmutableList.of(),
            context);
    Assert.assertEquals(voidInfoPlugin.getStatus(), PaymentPluginStatus.CANCELED);
  }

  @Test(groups = "integration")
  public void testSuccessfulCapture() throws PaymentPluginApiException, PaymentApiException {
    final UUID kbAccountId = account.getId();

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
    final UUID kbPaymentMethodId = UUID.randomUUID();
    AdyenPaymentMethodPlugin AdyenPaymentMethodPlugin =
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, ImmutableList.of());

    adyenPaymentPluginApi.addPaymentMethod(
        kbAccountId,
        kbPaymentMethodId,
        AdyenPaymentMethodPlugin,
        true,
        ImmutableList.of(),
        context);

    final Payment payment =
        TestUtils.buildPayment(kbAccountId, kbPaymentMethodId, account.getCurrency(), killbillApi);
    final PaymentTransaction captureTransaction =
        TestUtils.buildPaymentTransaction(
            payment, TransactionType.AUTHORIZE, BigDecimal.TEN, payment.getCurrency());

    final PaymentTransactionInfoPlugin captureInfoPlugin =
        adyenPaymentPluginApi.capturePayment(
            kbAccountId,
            payment.getId(),
            captureTransaction.getId(),
            kbPaymentMethodId,
            captureTransaction.getAmount(),
            captureTransaction.getCurrency(),
            ImmutableList.of(),
            context);
    TestUtils.updatePaymentTransaction(captureTransaction, captureInfoPlugin);
    Assert.assertEquals(captureInfoPlugin.getStatus(), PaymentPluginStatus.CANCELED);
  }

  @Test(groups = "integration")
  public void testSuccessfulCredit() throws PaymentPluginApiException, PaymentApiException {
    final UUID kbAccountId = account.getId();

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
    final UUID kbPaymentMethodId = UUID.randomUUID();
    AdyenPaymentMethodPlugin AdyenPaymentMethodPlugin =
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, ImmutableList.of());

    adyenPaymentPluginApi.addPaymentMethod(
        kbAccountId,
        kbPaymentMethodId,
        AdyenPaymentMethodPlugin,
        true,
        ImmutableList.of(),
        context);

    final Payment payment =
        TestUtils.buildPayment(kbAccountId, kbPaymentMethodId, account.getCurrency(), killbillApi);
    final PaymentTransaction creditTransaction =
        TestUtils.buildPaymentTransaction(
            payment, TransactionType.AUTHORIZE, BigDecimal.TEN, payment.getCurrency());

    final PaymentTransactionInfoPlugin creditInfoPlugin =
        adyenPaymentPluginApi.creditPayment(
            kbAccountId,
            payment.getId(),
            creditTransaction.getId(),
            kbPaymentMethodId,
            creditTransaction.getAmount(),
            creditTransaction.getCurrency(),
            ImmutableList.of(),
            context);
    TestUtils.updatePaymentTransaction(creditTransaction, creditInfoPlugin);
    Assert.assertEquals(creditInfoPlugin.getStatus(), PaymentPluginStatus.CANCELED);
  }

  @Test(groups = "integration")
  public void testGetPaymentMethodDetail() throws PaymentPluginApiException {
    final UUID kbAccountId = account.getId();

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 0);
    final UUID kbPaymentMethodId = UUID.randomUUID();
    AdyenPaymentMethodPlugin AdyenPaymentMethodPlugin =
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, ImmutableList.of());

    adyenPaymentPluginApi.addPaymentMethod(
        kbAccountId,
        kbPaymentMethodId,
        AdyenPaymentMethodPlugin,
        true,
        ImmutableList.of(),
        context);

    Assert.assertEquals(syncPaymentMethods(kbAccountId).size(), 1);

    PaymentMethodPlugin test =
        adyenPaymentPluginApi.getPaymentMethodDetail(kbAccountId, kbPaymentMethodId, null, context);
    Assert.assertEquals(test.getKbPaymentMethodId(), AdyenPaymentMethodPlugin.getKbPaymentMethodId());
  }

  @Test(groups = "integration")
  public void testHealthcheck() {
    final Healthcheck healthcheck = new AdyenHealthcheck();
    Assert.assertTrue(healthcheck.getHealthStatus(null, null).isHealthy());
  }

  @Test(groups = "integration")
  public void testInfoPlugin() throws PaymentPluginApiException, PaymentApiException {
    AdyenPaymentMethodsRecord methodRecord = new AdyenPaymentMethodsRecord();
    methodRecord.setKbAccountId(account.getId().toString());
    methodRecord.setIsDefault((short) 1);

    methodRecord.setKbPaymentMethodId(UUID.randomUUID().toString());
    methodRecord.setKbTenantId(context.getTenantId().toString());

    methodRecord.setCreatedDate(LocalDateTime.now());
    Assert.assertEquals(AdyenPaymentMethodInfoPlugin.build(methodRecord).getAccountId(), account.getId());
  }

  private List<PaymentMethodInfoPlugin> syncPaymentMethods(UUID kbAccountId)
      throws PaymentPluginApiException {
    return adyenPaymentPluginApi.getPaymentMethods(kbAccountId, true, ImmutableList.of(), context);
  }
  
  // Fails before the change: the token passed at creation was ignored.
  @Test(groups = "integration")
  public void testAddPaymentMethodWithExternalToken() throws Exception {
    final UUID kbPaymentMethodId = UUID.randomUUID();
    addPaymentMethod(kbPaymentMethodId, ImmutableList.of(
        new PluginProperty("recurringDetailReference", "TOKEN_FROM_MERCHANT", false),
        new PluginProperty("shopperReference", "customer-42", false)));

    final AdyenPaymentMethodsRecord record = dao.getPaymentMethod(kbPaymentMethodId.toString());
    // char(36) column: PostgreSQL returns the value right-padded with spaces
    Assert.assertEquals(record.getRecurringDetailReference().trim(), "TOKEN_FROM_MERCHANT");
  }

  // A failed creation must not leave a row behind: the retry with the same id has to succeed.
  @Test(groups = "integration")
  public void testAddPaymentMethodWithInvalidTokenLeavesNoRow() throws Exception {
    final UUID kbPaymentMethodId = UUID.randomUUID();
    // 41 characters: longer than the char(36) recurring_detail_reference column
    final String tooLongToken = "TOKEN_FROM_MERCHANT_0123456789_0123456789";
    Assert.expectThrows(RuntimeException.class, () -> addPaymentMethod(kbPaymentMethodId,
        ImmutableList.of(new PluginProperty("recurringDetailReference", tooLongToken, false))));
    Assert.assertNull(dao.getPaymentMethod(kbPaymentMethodId.toString()));

    addPaymentMethod(kbPaymentMethodId, ImmutableList.of(
        new PluginProperty("recurringDetailReference", "TOKEN_FROM_MERCHANT", false)));
    Assert.assertEquals(
        dao.getPaymentMethod(kbPaymentMethodId.toString()).getRecurringDetailReference().trim(),
        "TOKEN_FROM_MERCHANT");
  }

  // Regression: without the property nothing is stored (old behaviour).
  @Test(groups = "integration")
  public void testAddPaymentMethodWithoutToken() throws Exception {
    final UUID kbPaymentMethodId = UUID.randomUUID();
    addPaymentMethod(kbPaymentMethodId, ImmutableList.of(
        new PluginProperty("enableRecurring", "true", false)));

    Assert.assertNull(dao.getPaymentMethod(kbPaymentMethodId.toString()).getRecurringDetailReference());
  }

  @Test(groups = "integration")
  public void testShopperReferenceSelection() throws Exception {
    final UUID kbAccountId = account.getId();

    // 1. token + reference given together -> the given reference
    final UUID pm1 = UUID.randomUUID();
    addPaymentMethod(pm1, ImmutableList.of(
        new PluginProperty("recurringDetailReference", "TOKEN_1", false),
        new PluginProperty("shopperReference", "customer-42", false)));
    Assert.assertEquals(adyenPaymentPluginApi.getShopperReference(
        dao.getPaymentMethod(pm1.toString()), kbAccountId), "customer-42");

    // 2. reference given, token stored later by a webhook -> Kill Bill account id
    final UUID pm2 = UUID.randomUUID();
    addPaymentMethod(pm2, ImmutableList.of(
        new PluginProperty("enableRecurring", "true", false),
        new PluginProperty("shopperReference", "customer-42", false)));
    dao.updateRecurringDetailsPaymentMethod(pm2, context.getTenantId(), "TOKEN_FROM_WEBHOOK");
    Assert.assertEquals(adyenPaymentPluginApi.getShopperReference(
        dao.getPaymentMethod(pm2.toString()), kbAccountId), kbAccountId.toString());

    // 3. nothing given (existing payment methods) -> Kill Bill account id
    final UUID pm3 = UUID.randomUUID();
    addPaymentMethod(pm3, ImmutableList.of(new PluginProperty("enableRecurring", "true", false)));
    dao.updateRecurringDetailsPaymentMethod(pm3, context.getTenantId(), "TOKEN_FROM_WEBHOOK");
    Assert.assertEquals(adyenPaymentPluginApi.getShopperReference(
        dao.getPaymentMethod(pm3.toString()), kbAccountId), kbAccountId.toString());

    // 4. the given reference is returned exactly as given (it is an opaque Adyen key)
    final UUID pm4 = UUID.randomUUID();
    addPaymentMethod(pm4, ImmutableList.of(
        new PluginProperty("recurringDetailReference", "TOKEN_4", false),
        new PluginProperty("shopperReference", "customer-43 ", false)));
    Assert.assertEquals(adyenPaymentPluginApi.getShopperReference(
        dao.getPaymentMethod(pm4.toString()), kbAccountId), "customer-43 ");
  }

  @Test(groups = "integration")
  public void testPaymentInfoReturnsPspReferenceAsSecondReference() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbTransactionId = UUID.randomUUID();
    final String sessionId = UUID.randomUUID().toString();
    addPendingTransaction(kbPaymentId, kbTransactionId, TransactionType.PURCHASE, sessionId);
    saveResult(kbTransactionId, "PSP0000000000001", PaymentPluginStatus.PROCESSED);

    assertPaymentReferences(kbPaymentId, kbTransactionId, sessionId, "PSP0000000000001");
  }

  @Test(groups = "integration")
  public void testPaymentInfoReturnsOwnPspReferenceOfRefund() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbPurchaseId = UUID.randomUUID();
    final UUID kbRefundId = UUID.randomUUID();
    final String sessionId = UUID.randomUUID().toString();
    addPendingTransaction(kbPaymentId, kbPurchaseId, TransactionType.PURCHASE, sessionId);
    saveResult(kbPurchaseId, "PSP0000000000002", PaymentPluginStatus.PROCESSED);
    addPendingTransaction(kbPaymentId, kbRefundId, TransactionType.REFUND, null);
    saveResult(kbRefundId, "RFD0000000000002", PaymentPluginStatus.PROCESSED);

    assertPaymentReferences(kbPaymentId, kbPurchaseId, sessionId, "PSP0000000000002");
    assertPaymentReferences(kbPaymentId, kbRefundId, null, "RFD0000000000002");
  }

  @Test(groups = "integration")
  public void testPaymentInfoReturnsPspReferenceOfRefusedPurchase() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbTransactionId = UUID.randomUUID();
    final String sessionId = UUID.randomUUID().toString();
    addPendingTransaction(kbPaymentId, kbTransactionId, TransactionType.PURCHASE, sessionId);
    saveResult(kbTransactionId, "PSP0000000000003", PaymentPluginStatus.ERROR);

    assertPaymentReferences(kbPaymentId, kbTransactionId, sessionId, "PSP0000000000003");
  }

  @Test(groups = "integration")
  public void testPaymentInfoWithoutPspReference() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbTransactionId = UUID.randomUUID();
    final String sessionId = UUID.randomUUID().toString();
    addPendingTransaction(kbPaymentId, kbTransactionId, TransactionType.PURCHASE, sessionId);

    assertPaymentReferences(kbPaymentId, kbTransactionId, sessionId, null);
  }

  private void addPaymentMethod(final UUID kbPaymentMethodId, final List<PluginProperty> props)
      throws PaymentPluginApiException {
    adyenPaymentPluginApi.addPaymentMethod(account.getId(), kbPaymentMethodId,
        new AdyenPaymentMethodPlugin(kbPaymentMethodId, kbPaymentMethodId.toString(), true, props),
        true, ImmutableList.of(), context);
  }

  private void addPendingTransaction(
          final UUID kbPaymentId,
          final UUID kbTransactionId,
          final TransactionType transactionType,
          final String sessionId)
          throws Exception {
    dao.addResponse(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            transactionType,
            new BigDecimal("10"),
            account.getCurrency(),
            PaymentPluginStatus.PENDING,
            sessionId,
            new ProcessorOutputDTO(),
            context.getTenantId());
  }

  /**
   * Saves the transaction's result the way the plugin does when Adyen's notification arrives.
   */
  private void saveResult(
          final UUID kbTransactionId, final String pspReference, final PaymentPluginStatus status)
          throws Exception {
    final ProcessorOutputDTO result = new ProcessorOutputDTO();
    result.setPspReferenceCode(pspReference);
    result.setStatus(status);
    dao.updateResponse(kbTransactionId, result, context.getTenantId());
  }

  /**
   * Asserts the references getPaymentInfo returns for the transaction.
   */
  private void assertPaymentReferences(
          final UUID kbPaymentId,
          final UUID kbTransactionId,
          final String firstPaymentReferenceId,
          final String secondPaymentReferenceId)
          throws Exception {
    final PaymentTransactionInfoPlugin info =
            adyenPaymentPluginApi
                    .getPaymentInfo(account.getId(), kbPaymentId, ImmutableList.of(), context)
                    .stream()
                    .filter(i -> kbTransactionId.equals(i.getKbTransactionPaymentId()))
                    .findFirst()
                    .orElse(null);
    Assert.assertNotNull(info, "No payment info for transaction " + kbTransactionId);
    Assert.assertEquals(info.getFirstPaymentReferenceId(), firstPaymentReferenceId);
    Assert.assertEquals(info.getSecondPaymentReferenceId(), secondPaymentReferenceId);
  }

}
