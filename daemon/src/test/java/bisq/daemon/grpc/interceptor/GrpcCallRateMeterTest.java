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
package bisq.daemon.grpc.interceptor;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GrpcCallRateMeterTest {
    // The daemon logs the text. In a Turkish default locale MINUTES became "mınute".
    @Test
    void theTimeUnitOfTheProgressTextDoesNotDependOnTheDefaultLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            GrpcCallRateMeter rateMeter = new GrpcCallRateMeter(2, TimeUnit.MINUTES);
            rateMeter.checkAndIncrement();

            assertEquals("GetVersion has been called 1 time in the last minute, rate limit is 2/minute",
                    rateMeter.getCallsCountProgress("io.bisq.protobuffer.GetVersion/GetVersion"));
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }
}
