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

package bisq.core.filter;

import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.provider.PriceFeedNodeAddressProvider;

import bisq.common.config.Config;

import java.nio.file.Files;
import java.nio.file.Path;

import java.io.IOException;

import java.util.ArrayList;
import java.util.List;

import org.mockito.InOrder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

public class NodeBanServiceTest {
    @TempDir
    Path tmpDir;
    private Path configFile;
    private TestSecurityAdvisoryPolicy securityAdvisoryPolicy;
    private final PriceFeedNodeAddressProvider priceFeedNodeAddressProvider = mock(PriceFeedNodeAddressProvider.class);
    private NodeBanService nodeBanService;

    @BeforeEach
    void setUp() throws IOException {
        configFile = tmpDir.resolve("bisq.properties");
        Files.writeString(configFile, "bannedSeedNodes=last-start.onion:8000\notherOption=keep\n");
        nodeBanService = createService();
    }

    // With its own policy, as a service created before would write as well
    private NodeBanService createService(String... commandLineOptions) {
        List<String> args = new ArrayList<>(List.of("--configFile=" + configFile, "--userDataDir=" + tmpDir));
        args.addAll(List.of(commandLineOptions));
        securityAdvisoryPolicy = new TestSecurityAdvisoryPolicy();
        return new NodeBanService(new Config(args.toArray(new String[0])), priceFeedNodeAddressProvider, securityAdvisoryPolicy);
    }

    // The bans of the filter of the last start stay until the node knows whether a filter is there
    @Test
    void removesNothingBeforeTheFilterIsKnown() throws IOException {
        securityAdvisoryPolicy.changed();

        assertEquals("bannedSeedNodes=last-start.onion:8000\notherOption=keep\n", Files.readString(configFile));
        verify(priceFeedNodeAddressProvider, never()).applyBannedNodes(any());
    }

    // The node may never learn whether there is a filter, for example if no seed node answers
    @Test
    void addsTheAcceptedNodeSecurityAdvisoryBeforeTheFilterIsKnown() throws IOException {
        Files.writeString(configFile, "bannedSeedNodes=last-start.onion:8000\nbannedPriceRelayNodes=lastprice\n");
        nodeBanService = createService();

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, "noticeprice");

        assertEquals(List.of("bannedSeedNodes=last-start.onion:8000,notice-seed.onion:8000",
                        "bannedPriceRelayNodes=lastprice,noticeprice"),
                Files.readString(configFile).lines().toList());
        verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("lastprice", "noticeprice"));

        nodeBanService.clearFilterBans();
        assertEquals(List.of("bannedSeedNodes=notice-seed.onion:8000", "bannedPriceRelayNodes=noticeprice"),
                Files.readString(configFile).lines().toList());
    }

    @Test
    void removesAWithdrawnNodeBanOfThisRunBeforeTheFilterIsKnown() throws IOException {
        Files.writeString(configFile, "bannedSeedNodes=last-start.onion:8000\nbannedPriceRelayNodes=lastprice\n");
        nodeBanService = createService();
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.BTC_NODE, "notice-btc.onion:8333");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, "noticeprice");

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE);
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.BTC_NODE);
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE);

        assertEquals(List.of("bannedSeedNodes=last-start.onion:8000", "bannedPriceRelayNodes=lastprice"),
                Files.readString(configFile).lines().toList());
        InOrder order = inOrder(priceFeedNodeAddressProvider);
        order.verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("lastprice", "noticeprice"));
        order.verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("lastprice"));
    }

    // The last run could not write them, or the security advisories were restored from a backup
    @Test
    void addsTheRestoredNodeBansAtTheStart() throws IOException {
        securityAdvisoryPolicy.appliedValues.put(SecurityAdvisoryEntry.Kind.SEED_NODE, List.of("notice-seed.onion:8000"));
        securityAdvisoryPolicy.appliedValues.put(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, List.of("noticeprice"));

        nodeBanService.onAllServicesInitialized();

        assertEquals(List.of("bannedSeedNodes=last-start.onion:8000,notice-seed.onion:8000",
                        "otherOption=keep",
                        "bannedPriceRelayNodes=noticeprice"),
                Files.readString(configFile).lines().toList());
        verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("noticeprice"));
    }

    // The command line can set the options of a run, so they do not tell what the config file contains
    @Test
    void addsAnAcceptedNodeBanWhichTheCommandLineContains() throws IOException {
        Files.writeString(configFile, "otherOption=keep\n");
        nodeBanService = createService("--bannedSeedNodes=notice-seed.onion:8000");

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000");

        assertEquals(List.of("otherOption=keep", "bannedSeedNodes=notice-seed.onion:8000"),
                Files.readString(configFile).lines().toList());
    }

    @Test
    void keepsTheBansOfTheFileIfTheCommandLineSetsTheOptions() throws IOException {
        Files.writeString(configFile, "bannedSeedNodes=last-start.onion:8000\nbannedPriceRelayNodes=lastprice\n");
        nodeBanService = createService("--bannedSeedNodes=run.onion:8000", "--bannedPriceRelayNodes=runprice");

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, "noticeprice");

        assertEquals(List.of("bannedSeedNodes=last-start.onion:8000,notice-seed.onion:8000",
                        "bannedPriceRelayNodes=lastprice,noticeprice"),
                Files.readString(configFile).lines().toList());
        verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("runprice", "noticeprice"));
    }

    @Test
    void thePriceRelayNodesApplyIfTheConfigFileCannotBeWritten() throws IOException {
        Files.delete(configFile);
        Files.createDirectory(configFile);

        nodeBanService.setFilterBans(List.of("seed.onion:8000"), List.of(), List.of("price"));

        verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("price"));
    }

    // A ban counts as saved only when its write has succeeded
    @Test
    void writesAnAcceptedBanAgainWhichCouldNotBeWritten() throws IOException {
        Files.delete(configFile);
        Files.createDirectory(configFile);
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000");

        Files.delete(configFile);
        securityAdvisoryPolicy.changed();

        assertEquals(List.of("bannedSeedNodes=last-start.onion:8000,notice-seed.onion:8000"),
                Files.readAllLines(configFile));
    }

    @Test
    void writesTheBansOfTheFilterTogetherWithTheAcceptedNodeSecurityAdvisory() throws IOException {
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000", "seed.onion:8000");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.BTC_NODE, "notice-btc.onion:8333");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, "noticeprice");

        nodeBanService.setFilterBans(List.of("seed.onion:8000"), List.of(), List.of("filterprice"));

        String content = Files.readString(configFile);
        assertEquals(List.of("bannedSeedNodes=seed.onion:8000,notice-seed.onion:8000",
                        "otherOption=keep",
                        "bannedBtcNodes=notice-btc.onion:8333",
                        "bannedPriceRelayNodes=filterprice,noticeprice"),
                content.lines().toList());
        verify(priceFeedNodeAddressProvider).applyBannedNodes(List.of("filterprice", "noticeprice"));
    }

    @Test
    void aSecurityAdvisoryBanStaysWhenTheFilterIsRemoved() throws IOException {
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "seed.onion:8000");
        nodeBanService.setFilterBans(List.of("seed.onion:8000", "other.onion:8000"), List.of(), List.of());

        nodeBanService.clearFilterBans();

        assertEquals(List.of("bannedSeedNodes=seed.onion:8000", "otherOption=keep"),
                Files.readString(configFile).lines().toList());
    }

    @Test
    void aDecisionWritesTheBansAgain() throws IOException {
        nodeBanService.clearFilterBans();
        assertEquals(List.of("otherOption=keep"), Files.readString(configFile).lines().toList());

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.BTC_NODE, "btc.onion:8333");

        assertEquals(List.of("otherOption=keep", "bannedBtcNodes=btc.onion:8333"),
                Files.readString(configFile).lines().toList());
    }

    // Applying the price relay nodes selects another node
    @Test
    void appliesThePriceRelayNodesOnlyWhenTheyChange() {
        nodeBanService.setFilterBans(List.of(), List.of(), List.of("price"));
        nodeBanService.setFilterBans(List.of("seed.onion:8000"), List.of(), List.of("price"));
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.SEED_NODE, "notice-seed.onion:8000");

        verify(priceFeedNodeAddressProvider, times(1)).applyBannedNodes(any());

        nodeBanService.clearFilterBans();
        verify(priceFeedNodeAddressProvider).applyBannedNodes(null);
    }
}
