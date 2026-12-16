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
package org.killbill.billing.plugin.adyen.api;

import com.adyen.model.ApiError;
import com.adyen.service.exception.ApiException;
import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.payment.api.PluginProperty;
import org.killbill.billing.payment.api.TransactionType;
import org.killbill.billing.payment.plugin.api.PaymentPluginStatus;
import org.killbill.billing.payment.plugin.api.PaymentTransactionInfoPlugin;
import org.killbill.billing.plugin.adyen.TestBase;
import org.killbill.billing.plugin.adyen.client.AdyenProcessorImpl;
import org.killbill.billing.plugin.adyen.client.AdyenSDKClientImpl;
import org.killbill.billing.plugin.adyen.core.resources.AdyenCheckoutService;
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * A request that Adyen refuses is recorded as CANCELED (Kill Bill PLUGIN_FAILURE) with Adyen's
 * error, instead of a PENDING transaction that no webhook will ever complete (#165).
 */
public class TestAdyenRejectedRequests extends TestBase {

  private AdyenSDKClientImpl client;
  private AdyenPaymentPluginApi api;

  @BeforeMethod(groups = "integration")
  public void setUpAdyenClient() {
    client = Mockito.mock(AdyenSDKClientImpl.class);
    api = Mockito.spy(adyenPaymentPluginApi);
    Mockito.doReturn(new AdyenProcessorImpl(client))
        .when(api)
        .getGatewayProcessor(Mockito.any(UUID.class));
  }

  @Test(groups = "integration")
  public void testStoredTokenPurchaseRefusedByAdyen() throws Exception {
    Mockito.doThrow(apiException(401, "000", "HTTP Status Response - Unauthorized"))
        .when(client)
        .purchase(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any());
    final UUID kbPaymentMethodId = addPaymentMethod("recurringDetailReference", "TOKEN_1");
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbTransactionId = UUID.randomUUID();

    final PaymentTransactionInfoPlugin info =
        api.purchasePayment(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            kbPaymentMethodId,
            BigDecimal.TEN,
            Currency.USD,
            ImmutableList.of(),
            context);

    assertRefused(
        info, kbPaymentId, kbTransactionId, "000", "HTTP 401: HTTP Status Response - Unauthorized");
  }

  @Test(groups = "integration")
  public void testStoredTokenPurchaseServerErrorStaysPending() throws Exception {
    Mockito.doThrow(apiException(503, "000", "Service Unavailable"))
        .when(client)
        .purchase(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any());
    final UUID kbPaymentMethodId = addPaymentMethod("recurringDetailReference", "TOKEN_1");
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbTransactionId = UUID.randomUUID();

    final PaymentTransactionInfoPlugin info =
        api.purchasePayment(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            kbPaymentMethodId,
            BigDecimal.TEN,
            Currency.USD,
            ImmutableList.of(),
            context);

    // The payment may have been created on Adyen's side: its webhook settles it
    Assert.assertEquals(info.getStatus(), PaymentPluginStatus.PENDING);
    Assert.assertNull(info.getGatewayErrorCode());
    Assert.assertEquals(transactionStatus(kbTransactionId), PaymentPluginStatus.PENDING.name());
  }

  @Test(groups = "integration")
  public void testCheckoutSessionNotCreated() throws Exception {
    Mockito.doThrow(new IOException("Connection reset"))
        .when(client)
        .checkoutsessions(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.anyBoolean(),
            Mockito.any());
    final UUID kbPaymentMethodId = addPaymentMethod("enableRecurring", "true");
    final UUID kbPaymentId = UUID.randomUUID();
    final UUID kbTransactionId = UUID.randomUUID();

    final PaymentTransactionInfoPlugin info =
        api.purchasePayment(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            kbPaymentMethodId,
            BigDecimal.TEN,
            Currency.USD,
            ImmutableList.of(new PluginProperty(AdyenCheckoutService.IS_CHECKOUT, "true", false)),
            context);

    assertRefused(
        info,
        kbPaymentId,
        kbTransactionId,
        null,
        "Adyen checkout session not created: Connection reset");
    Assert.assertTrue(info.getProperties().isEmpty());
  }

  @Test(groups = "integration")
  public void testRefundRefusedByAdyen() throws Exception {
    Mockito.doThrow(apiException(422, "167", "Original pspReference required for this operation"))
        .when(client)
        .refund(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());
    final UUID kbPaymentId = addProcessedPurchase();
    final UUID kbTransactionId = UUID.randomUUID();

    final PaymentTransactionInfoPlugin info =
        api.refundPayment(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            UUID.randomUUID(),
            new BigDecimal("5"),
            Currency.USD,
            ImmutableList.of(),
            context);

    assertRefused(
        info,
        kbPaymentId,
        kbTransactionId,
        "167",
        "HTTP 422: Original pspReference required for this operation");
  }

  @Test(groups = "integration")
  public void testVoidRefusedByAdyen() throws Exception {
    Mockito.doThrow(apiException(403, "010", "Not allowed"))
        .when(client)
        .reversal(Mockito.any(), Mockito.any());
    final UUID kbPaymentId = addProcessedPurchase();
    final UUID kbTransactionId = UUID.randomUUID();

    final PaymentTransactionInfoPlugin info =
        api.voidPayment(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            UUID.randomUUID(),
            ImmutableList.of(),
            context);

    assertRefused(info, kbPaymentId, kbTransactionId, "010", "HTTP 403: Not allowed");
  }

  @Test(groups = "integration")
  public void testLongErrorMessageIsStoredTruncated() throws Exception {
    final String longMessage = Strings.repeat("x", 100);
    Mockito.doThrow(apiException(422, "702", longMessage))
        .when(client)
        .reversal(Mockito.any(), Mockito.any());
    final UUID kbPaymentId = addProcessedPurchase();
    final UUID kbTransactionId = UUID.randomUUID();

    final PaymentTransactionInfoPlugin info =
        api.voidPayment(
            account.getId(),
            kbPaymentId,
            kbTransactionId,
            UUID.randomUUID(),
            ImmutableList.of(),
            context);

    // Kill Bill gets the full message; adyen_responses keeps the first 64 characters
    Assert.assertEquals(info.getStatus(), PaymentPluginStatus.CANCELED);
    Assert.assertEquals(info.getGatewayError(), "HTTP 422: " + longMessage);
    final PaymentTransactionInfoPlugin reloaded = reload(kbPaymentId, kbTransactionId);
    Assert.assertEquals(reloaded.getGatewayErrorCode(), "702");
    Assert.assertEquals(
        reloaded.getGatewayError(), ("HTTP 422: " + longMessage).substring(0, 64));
  }

  private UUID addPaymentMethod(final String propertyKey, final String propertyValue)
      throws Exception {
    final UUID kbPaymentMethodId = UUID.randomUUID();
    final List<PluginProperty> properties =
        ImmutableList.of(new PluginProperty(propertyKey, propertyValue, false));
    api.addPaymentMethod(
        account.getId(),
        kbPaymentMethodId,
        new AdyenPaymentMethodPlugin(
            kbPaymentMethodId, kbPaymentMethodId.toString(), true, properties),
        true,
        ImmutableList.of(),
        context);
    return kbPaymentMethodId;
  }

  private UUID addProcessedPurchase() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    dao.addResponse(
        account.getId(),
        kbPaymentId,
        UUID.randomUUID(),
        TransactionType.PURCHASE,
        BigDecimal.TEN,
        Currency.USD,
        PaymentPluginStatus.PROCESSED,
        null,
        new ProcessorOutputDTO(),
        context.getTenantId());
    return kbPaymentId;
  }

  private String transactionStatus(final UUID kbTransactionId) throws Exception {
    return dao.getResponseFromMerchantReference(kbTransactionId.toString()).getTransactionStatus();
  }

  private void assertRefused(
      final PaymentTransactionInfoPlugin info,
      final UUID kbPaymentId,
      final UUID kbTransactionId,
      final String errorCode,
      final String errorMessage)
      throws Exception {
    Assert.assertEquals(info.getStatus(), PaymentPluginStatus.CANCELED);
    Assert.assertEquals(info.getGatewayErrorCode(), errorCode);
    Assert.assertEquals(info.getGatewayError(), errorMessage);
    Assert.assertNull(info.getFirstPaymentReferenceId());
    Assert.assertEquals(transactionStatus(kbTransactionId), PaymentPluginStatus.CANCELED.name());

    // The error is kept when the payment is read again from the plugin
    final PaymentTransactionInfoPlugin reloaded = reload(kbPaymentId, kbTransactionId);
    Assert.assertEquals(reloaded.getStatus(), PaymentPluginStatus.CANCELED);
    Assert.assertEquals(reloaded.getGatewayErrorCode(), errorCode);
    Assert.assertEquals(reloaded.getGatewayError(), errorMessage);
  }

  private PaymentTransactionInfoPlugin reload(final UUID kbPaymentId, final UUID kbTransactionId)
      throws Exception {
    return api.getPaymentInfo(account.getId(), kbPaymentId, ImmutableList.of(), context).stream()
        .filter(transaction -> kbTransactionId.equals(transaction.getKbTransactionPaymentId()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No transaction " + kbTransactionId));
  }

  private static ApiException apiException(
      final int status, final String errorCode, final String message) {
    final ApiException e = new ApiException("HTTP Exception", status);
    final ApiError error = new ApiError();
    error.setStatus(status);
    error.setErrorCode(errorCode);
    error.setMessage(message);
    e.setError(error);
    return e;
  }
}
