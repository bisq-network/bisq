/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.core.util;

import bisq.common.config.Config;

import com.google.common.base.Splitter;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * Values of the release which differ between the Bitcoin networks. Each network has a resource in the format of Java
 * properties, for example <code>btcfeereceivers/btc_mainnet.btcfeereceivers</code>.
 */
public class NetworkProperties {
    private static final Splitter COMMA_SPLITTER = Splitter.on(',').trimResults().omitEmptyStrings();

    private final Properties properties = new Properties();

    public NetworkProperties(String name) {
        String resource = "/" + name + "/" +
                Config.baseCurrencyNetwork().name().toLowerCase(Locale.ENGLISH) + "." + name;
        try (InputStream inputStream = NetworkProperties.class.getResourceAsStream(resource)) {
            if (inputStream != null) {
                properties.load(inputStream);
            } else if (Config.baseCurrencyNetwork().isMainnet()) {
                throw new IllegalStateException("Resource not found: " + resource);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load resource " + resource, e);
        }
    }

    public List<String> getList(String key) {
        return COMMA_SPLITTER.splitToList(properties.getProperty(key, ""));
    }
}
