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

import com.google.common.collect.ImmutableList;
import java.math.BigDecimal;
import java.util.UUID;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.payment.api.TransactionType;
import org.killbill.billing.payment.plugin.api.PaymentPluginStatus;
import org.killbill.billing.payment.plugin.api.PaymentTransactionInfoPlugin;
import org.killbill.billing.plugin.adyen.TestBase;
import org.killbill.billing.plugin.adyen.client.AdyenProcessorImpl;
import org.killbill.billing.plugin.adyen.client.AdyenSDKClientImpl;
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/** Refunds and voids are sent with the pspReference of the successful purchase (#172). */
public class TestAdyenRefundAndVoid extends TestBase {

  private static final String PURCHASE_PSP_REFERENCE = "PURCHASE_PSP_REFERENCE";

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
  public void testSecondRefund() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    addPurchase(kbPaymentId, PaymentPluginStatus.PROCESSED, PURCHASE_PSP_REFERENCE);
    addProcessedRefund(kbPaymentId);

    Assert.assertEquals(refund(kbPaymentId).getStatus(), PaymentPluginStatus.PENDING);

    Mockito.verify(client, Mockito.times(2))
        .refund(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.eq(PURCHASE_PSP_REFERENCE));
  }

  @Test(groups = "integration")
  public void testVoidAfterRefund() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    addPurchase(kbPaymentId, PaymentPluginStatus.PROCESSED, PURCHASE_PSP_REFERENCE);
    addProcessedRefund(kbPaymentId);

    final PaymentTransactionInfoPlugin info =
        api.voidPayment(
            account.getId(),
            kbPaymentId,
            UUID.randomUUID(),
            UUID.randomUUID(),
            ImmutableList.of(),
            context);

    Assert.assertEquals(info.getStatus(), PaymentPluginStatus.PENDING);
    Mockito.verify(client).reversal(Mockito.any(), Mockito.eq(PURCHASE_PSP_REFERENCE));
  }

  @Test(groups = "integration")
  public void testRefundAfterFailedPurchaseAttempt() throws Exception {
    final UUID kbPaymentId = UUID.randomUUID();
    addPurchase(kbPaymentId, PaymentPluginStatus.ERROR, "REFUSED_PSP_REFERENCE");
    addPurchase(kbPaymentId, PaymentPluginStatus.PROCESSED, PURCHASE_PSP_REFERENCE);

    Assert.assertEquals(refund(kbPaymentId).getStatus(), PaymentPluginStatus.PENDING);

    Mockito.verify(client)
        .refund(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.eq(PURCHASE_PSP_REFERENCE));
  }

  private void addPurchase(
      final UUID kbPaymentId, final PaymentPluginStatus status, final String pspReference)
      throws Exception {
    final UUID kbTransactionId = UUID.randomUUID();
    dao.addResponse(
        account.getId(),
        kbPaymentId,
        kbTransactionId,
        TransactionType.PURCHASE,
        new BigDecimal("20"),
        Currency.CHF,
        PaymentPluginStatus.PENDING,
        null,
        new ProcessorOutputDTO(),
        context.getTenantId());
    applyNotification(kbTransactionId, status, pspReference);
  }

  private void addProcessedRefund(final UUID kbPaymentId) throws Exception {
    applyNotification(
        refund(kbPaymentId).getKbTransactionPaymentId(),
        PaymentPluginStatus.PROCESSED,
        "REFUND_PSP_REFERENCE");
  }

  private void applyNotification(
      final UUID kbTransactionId, final PaymentPluginStatus status, final String pspReference)
      throws Exception {
    final ProcessorOutputDTO notification = new ProcessorOutputDTO();
    notification.setPspReferenceCode(pspReference);
    notification.setStatus(status);
    dao.updateResponse(kbTransactionId, notification, context.getTenantId());
  }

  private PaymentTransactionInfoPlugin refund(final UUID kbPaymentId) throws Exception {
    return api.refundPayment(
        account.getId(),
        kbPaymentId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        new BigDecimal("3"),
        Currency.CHF,
        ImmutableList.of(),
        context);
  }
}
