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

package org.killbill.billing.plugin.adyen.core;

import jakarta.annotation.Nullable;
import java.util.Properties;
import java.util.UUID;
import org.killbill.billing.osgi.libs.killbill.OSGIKillbillAPI;
import org.killbill.billing.plugin.api.notification.PluginTenantConfigurableConfigurationHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * When per-tenant config changes are made, the plugin automatically gets notified (and prints a log
 * trace)
 *
 * <pre>{@code
 * curl -v \
 *      -X POST \
 *      -u admin:password \
 *      -H "Content-Type: text/plain" \
 *      -H "X-Killbill-ApiKey: bob" \
 *      -H "X-Killbill-ApiSecret: lazar" \
 *      -H "X-Killbill-CreatedBy: demo" \
 *      -d 'key1=foo1
 * key2=foo2' \
 *      "http://127.0.0.1:8080/1.0/kb/tenants/uploadPluginConfig/adyen-plugin"
 * }</pre>
 */
public class AdyenConfigurationHandler
    extends PluginTenantConfigurableConfigurationHandler<AdyenConfigProperties> {

  private static final Logger logger = LoggerFactory.getLogger(AdyenConfigurationHandler.class);

  private final String region;

  public AdyenConfigurationHandler(
      final String region, final String pluginName, final OSGIKillbillAPI osgiKillbillAPI) {
    super(pluginName, osgiKillbillAPI);
    this.region = region;
  }

  @Override
  protected AdyenConfigProperties createConfigurable(final Properties properties) {
    return new AdyenConfigProperties(properties, region);
  }

  /**
   * Runs when a tenant configuration is first loaded and every time it is uploaded, so a LIVE
   * configuration without the live endpoint URL prefix, or an unsupported recurring processing
   * model, is reported right away rather than on the first payment. The tenant configuration is
   * read again for these checks, which only happen on those (infrequent) events.
   */
  @Override
  protected void configure(@Nullable final UUID kbTenantId) {
    super.configure(kbTenantId);
    final Properties properties = getTenantConfigurationAsProperties(kbTenantId);
    if (properties != null) {
      final AdyenConfigProperties adyenConfigProperties = createConfigurable(properties);
      warnIfLiveEndpointUrlPrefixMissing(adyenConfigProperties, "tenant " + kbTenantId);
      warnIfRecurringProcessingModelInvalid(adyenConfigProperties, "tenant " + kbTenantId);
    }
  }

  void warnIfLiveEndpointUrlPrefixMissing(
      final AdyenConfigProperties adyenConfigProperties, final String configurationSource) {
    if (adyenConfigProperties.isLiveEndpointUrlPrefixMissing()) {
      logger.warn(
          "Adyen configuration for {}: {}",
          configurationSource,
          AdyenConfigProperties.LIVE_ENDPOINT_URL_PREFIX_MISSING);
    }
  }

  void warnIfRecurringProcessingModelInvalid(
      final AdyenConfigProperties adyenConfigProperties, final String configurationSource) {
    if (adyenConfigProperties.isRecurringProcessingModelInvalid()) {
      logger.warn(
          "Adyen configuration for {}: {}",
          configurationSource,
          AdyenConfigProperties.RECURRING_PROCESSING_MODEL_INVALID);
    }
  }
}
