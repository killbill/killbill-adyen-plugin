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
package org.killbill.billing.plugin.adyen.client;

import com.adyen.model.ApiError;
import com.adyen.service.exception.ApiException;
import java.io.IOException;
import java.math.BigDecimal;
import org.killbill.billing.catalog.api.Currency;
import org.killbill.billing.payment.plugin.api.PaymentPluginStatus;
import org.killbill.billing.plugin.adyen.api.PaymentMethod;
import org.killbill.billing.plugin.adyen.api.ProcessorInputDTO;
import org.killbill.billing.plugin.adyen.api.ProcessorOutputDTO;
import org.mockito.Mockito;
import org.testng.Assert;
import org.testng.annotations.Test;

/** A request that Adyen refuses is reported as CANCELED with Adyen's error (#165). */
public class TestAdyenProcessorImpl {

  @Test(groups = "fast")
  public void testPurchaseRefusedByAdyen() throws Exception {
    final AdyenSDKClientImpl client = Mockito.mock(AdyenSDKClientImpl.class);
    Mockito.doThrow(apiException(401, "000", "HTTP Status Response - Unauthorized"))
        .when(client)
        .purchase(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any());

    final ProcessorOutputDTO output = new AdyenProcessorImpl(client).processOneTimePayment(input());

    assertRejected(output, "000", "HTTP 401: HTTP Status Response - Unauthorized");
  }

  @Test(groups = "fast")
  public void testPurchaseRefusedWithoutErrorDetails() throws Exception {
    final AdyenSDKClientImpl client = Mockito.mock(AdyenSDKClientImpl.class);
    Mockito.doThrow(new ApiException("HTTP Exception", 422))
        .when(client)
        .purchase(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any());

    final ProcessorOutputDTO output = new AdyenProcessorImpl(client).processOneTimePayment(input());

    assertRejected(output, "422", "HTTP 422: HTTP Exception");
  }

  @Test(groups = "fast")
  public void testPurchaseRequestNotSent() throws Exception {
    final AdyenSDKClientImpl client = Mockito.mock(AdyenSDKClientImpl.class);
    // No HTTP status: the request could not be built or sent
    Mockito.doThrow(new ApiException("Invalid URI", 0))
        .when(client)
        .purchase(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any());

    final ProcessorOutputDTO output = new AdyenProcessorImpl(client).processOneTimePayment(input());

    assertRejected(output, null, "Invalid URI");
  }

  @Test(groups = "fast")
  public void testPurchaseServerErrorOrNetworkErrorStaysPending() throws Exception {
    final AdyenSDKClientImpl client = Mockito.mock(AdyenSDKClientImpl.class);
    // The payment may have been created: no status, the webhook settles it
    Mockito.doThrow(apiException(503, "000", "Service Unavailable"))
        .doThrow(new IOException("Read timed out"))
        .when(client)
        .purchase(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any());
    final AdyenProcessorImpl processor = new AdyenProcessorImpl(client);

    for (int i = 0; i < 2; i++) {
      final ProcessorOutputDTO output = processor.processOneTimePayment(input());
      Assert.assertNull(output.getStatus());
      Assert.assertNull(output.getGatewayErrorCode());
      Assert.assertNull(output.getFirstPaymentReferenceId());
    }
  }

  @Test(groups = "fast")
  public void testCheckoutSessionNotCreated() throws Exception {
    final AdyenSDKClientImpl client = Mockito.mock(AdyenSDKClientImpl.class);
    // Without a session the shopper cannot pay, whatever the failure
    Mockito.doThrow(apiException(500, "000", "Internal Server Error"))
        .doThrow(new IOException("Connection reset"))
        .when(client)
        .checkoutsessions(
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.any(),
            Mockito.anyBoolean(),
            Mockito.any());
    final AdyenProcessorImpl processor = new AdyenProcessorImpl(client);

    assertRejected(processor.processPayment(input()), "000", "HTTP 500: Internal Server Error");
    assertRejected(
        processor.processPayment(input()),
        null,
        "Adyen checkout session not created: Connection reset");
  }

  @Test(groups = "fast")
  public void testRefundAndVoidRefusedByAdyen() throws Exception {
    final AdyenSDKClientImpl client = Mockito.mock(AdyenSDKClientImpl.class);
    Mockito.doThrow(apiException(422, "167", "Original pspReference required for this operation"))
        .when(client)
        .refund(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());
    Mockito.doThrow(apiException(403, "010", "Not allowed"))
        .when(client)
        .reversal(Mockito.any(), Mockito.any());
    final AdyenProcessorImpl processor = new AdyenProcessorImpl(client);

    assertRejected(
        processor.refundPayment(input()),
        "167",
        "HTTP 422: Original pspReference required for this operation");
    assertRejected(processor.voidPayment(input()), "010", "HTTP 403: Not allowed");
  }

  private static ProcessorInputDTO input() {
    final ProcessorInputDTO input = new ProcessorInputDTO();
    input.setCurrency(Currency.EUR);
    input.setAmount(BigDecimal.TEN);
    input.setKbTransactionId("5f9d3c1e-2b7a-4c8e-9f10-0a1b2c3d4e5f");
    input.setKbAccountId("6a0e4d2f-3c8b-4d9f-8a21-1b2c3d4e5f60");
    input.setPspReference("PSP0000000000001");
    input.setPaymentMethod(PaymentMethod.RECURRING);
    return input;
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

  private static void assertRejected(
      final ProcessorOutputDTO output, final String errorCode, final String errorMessage) {
    Assert.assertEquals(output.getStatus(), PaymentPluginStatus.CANCELED);
    Assert.assertEquals(output.getGatewayErrorCode(), errorCode);
    Assert.assertEquals(output.getGatewayError(), errorMessage);
    Assert.assertNull(output.getFirstPaymentReferenceId());
  }
}
