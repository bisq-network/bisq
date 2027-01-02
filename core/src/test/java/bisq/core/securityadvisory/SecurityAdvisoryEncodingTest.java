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

package bisq.core.securityadvisory;

import bisq.core.filter.PaymentAccountFilter;

import bisq.network.p2p.storage.P2PDataStorage;

import bisq.common.crypto.Sig;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;
import bisq.common.util.Hex;

import java.security.PublicKey;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.SIGNERS;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.TRADE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.UNKNOWN_FIELD;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.accountFilter;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.securityAdvisory;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.sign;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signBytes;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signerKey;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.toSigner;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The bytes of a security advisory which a signer signs, see docs/specifications/application/security-advisories.md.
 */
public class SecurityAdvisoryEncodingTest {
    private static final long DATE = 1_800_000_000_000L;
    private static final SoftwareSecurityAdvisory SOFTWARE = new SoftwareSecurityAdvisory("1.10.14", "1.10.13", true, true, true, true, false);
    private static final SoftwareSecurityAdvisory SOFTWARE_WITH_TRADING = new SoftwareSecurityAdvisory("1.10.14", "1.10.13", true, true, true, true, true);
    private static final TradeSecurityAdvisory TRADE = new TradeSecurityAdvisory(List.of("a.onion:9999", "b.onion:9999"),
            List.of(accountFilter("DE1"), accountFilter("DE2")));
    private static final NodeSecurityAdvisory NODE = nodes(List.of(List.of("m1.onion:9999", "m2.onion:9999"),
            List.of("r.onion:9999"), List.of("s.onion:8000"), List.of("b.onion:8333"), List.of("pricenode")));
    private static final SoftwareSecurityAdvisory EMPTY_SOFTWARE = new SoftwareSecurityAdvisory("", "", false, false, false, false, false);
    private static final TradeSecurityAdvisory EMPTY_TRADE = new TradeSecurityAdvisory(List.of(), List.of());
    private static final NodeSecurityAdvisory EMPTY_NODE = nodes(List.of(List.of(), List.of(), List.of(), List.of(), List.of()));
    private static final List<SecurityAdvisoryContent> CONTENTS = List.of(SOFTWARE, SOFTWARE_WITH_TRADING, TRADE, NODE,
            EMPTY_SOFTWARE, EMPTY_TRADE, EMPTY_NODE,
            // Empty entries are written as well
            new TradeSecurityAdvisory(List.of(""), List.of(new PaymentAccountFilter("", "", ""))));


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Schema version 1
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Other implementations can create the bytes with protobuf
    @Test
    void theCanonicalEncodingIsTheProtobufEncoding() {
        for (SecurityAdvisoryContent content : CONTENTS) {
            SecurityAdvisory securityAdvisory = new SecurityAdvisory("BTC_MAINNET", DATE, content);

            assertArrayEquals(securityAdvisory.toProtoMessage().toByteArray(), securityAdvisory.encodeCanonical(), content.toString());
        }
    }

    @Test
    void readsEverySecurityAdvisoryWhichItWrites() throws Exception {
        for (SecurityAdvisoryContent content : CONTENTS) {
            SecurityAdvisory securityAdvisory = new SecurityAdvisory("BTC_MAINNET", DATE, content);

            assertEquals(securityAdvisory, SecurityAdvisory.fromBytes(securityAdvisory.encodeCanonical()), content.toString());
            assertEquals(1, SecurityAdvisory.fromBytes(securityAdvisory.encodeCanonical()).getSchemaVersion());
        }
    }

    // A node which encodes a security advisory of this schema version in other bytes refuses all its security advisories
    @Test
    void schemaVersionOneEncodesTheVectors() {
        assertEquals(vector("notice-v1-software.txt"), hex(new SecurityAdvisory("BTC_MAINNET", DATE, SOFTWARE)));
        assertEquals(vector("notice-v1-software-trading.txt"), hex(new SecurityAdvisory("BTC_MAINNET", DATE, SOFTWARE_WITH_TRADING)));
        assertEquals(vector("notice-v1-trade.txt"), hex(new SecurityAdvisory("BTC_MAINNET", DATE, TRADE)));
        assertEquals(vector("notice-v1-node.txt"), hex(new SecurityAdvisory("BTC_MAINNET", DATE, NODE)));
        assertEquals(vector("notice-v1-empty-node.txt"), hex(new SecurityAdvisory("BTC_MAINNET", DATE, EMPTY_NODE)));
    }

    @Test
    void schemaVersionOneLocksFieldNumbersTypesAndRules() {
        assertEquals(List.of("1 INT32 OMIT_DEFAULT", "2 STRING OMIT_EMPTY", "3 INT64 OMIT_DEFAULT",
                "4 ONEOF OMIT_NULL", "5 ONEOF OMIT_NULL", "6 ONEOF OMIT_NULL"), describe(SecurityAdvisory.SCHEMA_V1));
        assertSame(SoftwareSecurityAdvisory.SCHEMA_V1, SecurityAdvisory.SCHEMA_V1.getFields().get(3).getSchema());
        assertSame(TradeSecurityAdvisory.SCHEMA_V1, SecurityAdvisory.SCHEMA_V1.getFields().get(4).getSchema());
        assertSame(NodeSecurityAdvisory.SCHEMA_V1, SecurityAdvisory.SCHEMA_V1.getFields().get(5).getSchema());

        assertEquals(List.of("1 STRING OMIT_EMPTY", "2 STRING OMIT_EMPTY", "3 BOOL OMIT_DEFAULT",
                        "4 BOOL OMIT_DEFAULT", "5 BOOL OMIT_DEFAULT", "6 BOOL OMIT_DEFAULT", "7 BOOL OMIT_DEFAULT"),
                describe(SoftwareSecurityAdvisory.SCHEMA_V1));
        assertEquals(List.of("1 REPEATED_STRING LIST_ORDER", "2 REPEATED_COMPOSE LIST_ORDER"),
                describe(TradeSecurityAdvisory.SCHEMA_V1));
        assertSame(PaymentAccountFilter.SCHEMA, TradeSecurityAdvisory.SCHEMA_V1.getFields().get(1).getSchema());
        assertEquals(List.of("1 STRING OMIT_EMPTY", "2 STRING OMIT_EMPTY", "3 STRING OMIT_EMPTY"),
                describe(PaymentAccountFilter.SCHEMA));
        assertEquals(List.of("1 REPEATED_STRING LIST_ORDER", "2 REPEATED_STRING LIST_ORDER",
                        "3 REPEATED_STRING LIST_ORDER", "4 REPEATED_STRING LIST_ORDER", "5 REPEATED_STRING LIST_ORDER"),
                describe(NodeSecurityAdvisory.SCHEMA_V1));
        for (CanonicalSchema<?> schema : List.of(SecurityAdvisory.SCHEMA_V1, SoftwareSecurityAdvisory.SCHEMA_V1, TradeSecurityAdvisory.SCHEMA_V1,
                NodeSecurityAdvisory.SCHEMA_V1, PaymentAccountFilter.SCHEMA)) {
            assertEquals(CanonicalSchema.CURRENT_VERSION, schema.getVersion());
        }
    }

    // Protobuf reads each of these bytes as the signed security advisory. A node which took them would let anyone give one
    // security advisory other IDs and storage keys, and values outside the schema would travel with the signature.
    @Test
    void refusesEveryOtherEncodingOfTheSignedValues() throws Exception {
        SecurityAdvisory securityAdvisory = securityAdvisory(TRADE_SECURITY_ADVISORY, DATE);
        SignedSecurityAdvisory signedSecurityAdvisory = sign(securityAdvisory, signerKey(SecurityAdvisoryType.TRADE));
        byte[] version = {0x08, 0x01};
        byte[] network = lengthDelimited(2, securityAdvisory.getNetwork().getBytes(StandardCharsets.UTF_8));
        byte[] date = concat(new byte[]{0x18}, varint(DATE));
        byte[] content = lengthDelimited(5, CanonicalEncoder.DEFAULT.encode(TRADE_SECURITY_ADVISORY, TradeSecurityAdvisory.SCHEMA_V1));
        assertArrayEquals(signedSecurityAdvisory.getSecurityAdvisoryBytes(), concat(version, network, date, content));

        protobuf.SecurityAdvisory proto = securityAdvisory.toProtoMessage();
        protobuf.TradeSecurityAdvisory.Builder withFieldInEntry = proto.getTradeSecurityAdvisory().toBuilder();
        withFieldInEntry.setBannedPaymentAccounts(0, withFieldInEntry.getBannedPaymentAccounts(0).toBuilder()
                .setUnknownFields(UNKNOWN_FIELD));
        Map<String, byte[]> variants = new LinkedHashMap<>();
        variants.put("field outside the schema", proto.toBuilder()
                .setUnknownFields(UNKNOWN_FIELD)
                .build()
                .toByteArray());
        variants.put("field outside the schema in the content", proto.toBuilder()
                .setTradeSecurityAdvisory(proto.getTradeSecurityAdvisory().toBuilder().setUnknownFields(UNKNOWN_FIELD))
                .build()
                .toByteArray());
        variants.put("field outside the schema in an entry", proto.toBuilder().setTradeSecurityAdvisory(withFieldInEntry)
                .build()
                .toByteArray());
        variants.put("other order", concat(version, date, network, content));
        variants.put("field twice", concat(version, lengthDelimited(2, "BTC_OTHER".getBytes(StandardCharsets.UTF_8)),
                network, date, content));
        variants.put("version again", concat(version, network, date, content, version));
        variants.put("longer varint", concat(new byte[]{0x08, (byte) 0x81, 0x00}, network, date, content));
        variants.put("longer length", concat(version, new byte[]{0x12, (byte) (0x80 | securityAdvisory.getNetwork().length()),
                0x00}, securityAdvisory.getNetwork().getBytes(StandardCharsets.UTF_8), date, content));
        variants.put("other type before", concat(version, network, date, lengthDelimited(4, new byte[0]), content));

        for (Map.Entry<String, byte[]> variant : variants.entrySet()) {
            byte[] bytes = variant.getValue();
            assertEquals(securityAdvisory, SecurityAdvisory.fromProto(protobuf.SecurityAdvisory.parseFrom(bytes)), variant.getKey());

            assertThrows(IllegalArgumentException.class, () -> SecurityAdvisory.fromBytes(bytes), variant.getKey());
            assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedSecurityAdvisory(bytes, signedSecurityAdvisory.getSignature())),
                    variant.getKey());
        }
        assertEquals(Optional.of(toSigner(signerKey(SecurityAdvisoryType.TRADE))), SIGNERS.findSigner(signedSecurityAdvisory));
    }

    // Protobuf omits a value which is the default
    @Test
    void refusesADefaultValueWhichIsWritten() throws Exception {
        SecurityAdvisory securityAdvisory = new SecurityAdvisory("BTC_MAINNET", DATE, new SoftwareSecurityAdvisory("1.10.14", "", true, false, false, false, false));
        SignedSecurityAdvisory signedSecurityAdvisory = sign(securityAdvisory, signerKey(SecurityAdvisoryType.SOFTWARE));
        byte[] network = lengthDelimited(2, "BTC_MAINNET".getBytes(StandardCharsets.UTF_8));
        byte[] start = concat(new byte[]{0x08, 0x01}, network, new byte[]{0x18}, varint(DATE));
        byte[] version = lengthDelimited(1, "1.10.14".getBytes(StandardCharsets.UTF_8));
        byte[] stopsDao = {0x18, 0x01};
        assertArrayEquals(signedSecurityAdvisory.getSecurityAdvisoryBytes(), concat(start, lengthDelimited(4, concat(version, stopsDao))));

        for (byte[] content : List.of(concat(version, lengthDelimited(2, new byte[0]), stopsDao),
                concat(version, stopsDao, new byte[]{0x20, 0x00}))) {
            byte[] bytes = concat(start, lengthDelimited(4, content));
            assertEquals(securityAdvisory, SecurityAdvisory.fromProto(protobuf.SecurityAdvisory.parseFrom(bytes)));

            assertThrows(IllegalArgumentException.class, () -> SecurityAdvisory.fromBytes(bytes));
            assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedSecurityAdvisory(bytes, signedSecurityAdvisory.getSignature())));
        }
        byte[] withDefaultDate = concat(new byte[]{0x08, 0x01}, network, new byte[]{0x18, 0x00},
                lengthDelimited(4, concat(version, stopsDao)));
        assertThrows(IllegalArgumentException.class, () -> SecurityAdvisory.fromBytes(withDefaultDate));
    }

    // One key can sign several types, so a signature of one security advisory must not fit another with other values
    @Test
    void theSignatureCoversEveryValue() throws Exception {
        PgpTestKey key = PgpTestKey.generate();
        SecurityAdvisorySigners signers = new SecurityAdvisorySigners(Map.of(SecurityAdvisoryType.SOFTWARE, List.of(key.toSigner()),
                SecurityAdvisoryType.TRADE, List.of(key.toSigner()), SecurityAdvisoryType.NODE, List.of(key.toSigner())));
        List<SecurityAdvisory> securityAdvisories = new ArrayList<>();
        for (SecurityAdvisoryContent content : List.of(SOFTWARE, TRADE, NODE, EMPTY_SOFTWARE, EMPTY_TRADE, EMPTY_NODE)) {
            securityAdvisories.add(new SecurityAdvisory("BTC_MAINNET", DATE, content));
        }
        securityAdvisories.add(new SecurityAdvisory("BTC_REGTEST", DATE, SOFTWARE));
        securityAdvisories.add(new SecurityAdvisory("BTC_MAINNET", DATE + 1, SOFTWARE));
        securityAdvisories.addAll(changedSoftware().stream().map(content -> new SecurityAdvisory("BTC_MAINNET", DATE, content)).toList());
        securityAdvisories.addAll(changedTrade().stream().map(content -> new SecurityAdvisory("BTC_MAINNET", DATE, content)).toList());
        securityAdvisories.addAll(changedNode().stream().map(content -> new SecurityAdvisory("BTC_MAINNET", DATE, content)).toList());
        assertEquals(securityAdvisories.size(), securityAdvisories.stream().map(SecurityAdvisoryEncodingTest::hex).distinct().count());

        for (SecurityAdvisory securityAdvisory : securityAdvisories) {
            SignedSecurityAdvisory signedSecurityAdvisory = sign(securityAdvisory, key);
            assertEquals(Optional.of(key.toSigner()), signers.findSigner(signedSecurityAdvisory), securityAdvisory.toString());
            for (SecurityAdvisory otherSecurityAdvisory : securityAdvisories) {
                if (otherSecurityAdvisory != securityAdvisory) {
                    byte[] otherBytes = otherSecurityAdvisory.encodeCanonical();
                    assertEquals(otherSecurityAdvisory, SecurityAdvisory.fromBytes(otherBytes));
                    assertEquals(Optional.empty(), signers.findSigner(new SignedSecurityAdvisory(otherBytes,
                            signedSecurityAdvisory.getSignature())), securityAdvisory + " " + otherSecurityAdvisory);
                }
            }
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Other schema versions
    ///////////////////////////////////////////////////////////////////////////////////////////

    // This version cannot check what a later schema version adds
    @Test
    void refusesASecurityAdvisoryOfASchemaVersionWhichItDoesNotKnow() {
        protobuf.SecurityAdvisory proto = securityAdvisory(TRADE_SECURITY_ADVISORY, DATE).toProtoMessage();
        for (int schemaVersion : List.of(0, 2, -1)) {
            byte[] securityAdvisoryBytes = proto.toBuilder().setSchemaVersion(schemaVersion).build().toByteArray();
            // As a version which knows the schema version would sign it
            SignedSecurityAdvisory signedSecurityAdvisory = signBytes(securityAdvisoryBytes, schemaVersion, signerKey(SecurityAdvisoryType.TRADE));

            assertThrows(IllegalArgumentException.class, signedSecurityAdvisory::getSecurityAdvisory);
            assertEquals(Optional.empty(), SIGNERS.findSigner(signedSecurityAdvisory));
            assertThrows(IllegalArgumentException.class,
                    () -> new SecurityAdvisory(schemaVersion, "BTC_MAINNET", DATE, TRADE_SECURITY_ADVISORY));
        }
    }

    // The nodes of a later version need the security advisory, so this version stores and relays the entry as it is
    @Test
    void relaysASecurityAdvisoryWhichItCannotReadUnchanged() throws Exception {
        protobuf.SecurityAdvisory proto = securityAdvisory(TRADE_SECURITY_ADVISORY, DATE).toProtoMessage();
        for (byte[] securityAdvisoryBytes : List.of(proto.toBuilder().setSchemaVersion(2).build().toByteArray(),
                proto.toBuilder().setUnknownFields(UNKNOWN_FIELD).build().toByteArray())) {
            SignedSecurityAdvisory signedSecurityAdvisory = signBytes(securityAdvisoryBytes, signerKey(SecurityAdvisoryType.TRADE));
            byte[] payloadBytes = new SecurityAdvisoryPayload(signedSecurityAdvisory, Sig.generateKeyPair().getPublic())
                    .toProtoMessage()
                    .toByteArray();

            SecurityAdvisoryPayload relayed = SecurityAdvisoryPayload.fromProto(protobuf.StoragePayload.parseFrom(payloadBytes)
                    .getSecurityAdvisoryPayload());

            assertThrows(IllegalArgumentException.class, relayed.getSignedSecurityAdvisory()::getSecurityAdvisory);
            assertArrayEquals(payloadBytes, relayed.toProtoMessage().toByteArray());
            assertArrayEquals(payloadBytes, relayed.encodeCanonical());
        }
    }

    // So a copy with other bytes is another entry in the P2P network and cannot take the place of the original
    @Test
    void theStorageKeyCoversTheSecurityAdvisoryBytes() {
        SignedSecurityAdvisory signedSecurityAdvisory = sign(securityAdvisory(TRADE_SECURITY_ADVISORY, DATE), signerKey(SecurityAdvisoryType.TRADE));
        byte[] otherBytes = securityAdvisory(TRADE_SECURITY_ADVISORY, DATE).toProtoMessage().toBuilder()
                .setUnknownFields(UNKNOWN_FIELD)
                .build()
                .toByteArray();
        PublicKey owner = Sig.generateKeyPair().getPublic();

        assertFalse(Arrays.equals(P2PDataStorage.get32ByteHash(new SecurityAdvisoryPayload(signedSecurityAdvisory, owner)),
                P2PDataStorage.get32ByteHash(new SecurityAdvisoryPayload(new SignedSecurityAdvisory(otherBytes,
                        signedSecurityAdvisory.getSignature()), owner))));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Helpers
    ///////////////////////////////////////////////////////////////////////////////////////////

    private static List<SoftwareSecurityAdvisory> changedSoftware() {
        return List.of(SOFTWARE_WITH_TRADING,
                new SoftwareSecurityAdvisory("1.10.15", "1.10.13", true, true, true, true, false),
                new SoftwareSecurityAdvisory("", "1.10.13", true, true, true, true, false),
                new SoftwareSecurityAdvisory("1.10.14", "1.10.12", true, true, true, true, false),
                new SoftwareSecurityAdvisory("1.10.13", "1.10.14", true, true, true, true, false),
                new SoftwareSecurityAdvisory("1.10.14", "1.10.13", false, true, true, true, false),
                new SoftwareSecurityAdvisory("1.10.14", "1.10.13", true, false, true, true, false),
                new SoftwareSecurityAdvisory("1.10.14", "1.10.13", true, true, false, true, false),
                new SoftwareSecurityAdvisory("1.10.14", "1.10.13", true, true, true, false, false));
    }

    private static List<TradeSecurityAdvisory> changedTrade() {
        PaymentAccountFilter account = accountFilter("DE1");
        return List.of(new TradeSecurityAdvisory(List.of("b.onion:9999", "a.onion:9999"), TRADE.bannedPaymentAccounts()),
                new TradeSecurityAdvisory(List.of("a.onion:9999"), TRADE.bannedPaymentAccounts()),
                new TradeSecurityAdvisory(List.of("a.onion:9999", "b.onion:9999", "c.onion:9999"), TRADE.bannedPaymentAccounts()),
                new TradeSecurityAdvisory(List.of("a.onion:9999", "c.onion:9999"), TRADE.bannedPaymentAccounts()),
                new TradeSecurityAdvisory(TRADE.nodeAddressesBannedFromTrading(), List.of(accountFilter("DE2"), account)),
                new TradeSecurityAdvisory(TRADE.nodeAddressesBannedFromTrading(), List.of(account)),
                new TradeSecurityAdvisory(TRADE.nodeAddressesBannedFromTrading(), List.of(new PaymentAccountFilter("SEPA_INSTANT",
                        account.getGetMethodName(), account.getValue()), accountFilter("DE2"))),
                new TradeSecurityAdvisory(TRADE.nodeAddressesBannedFromTrading(), List.of(new PaymentAccountFilter(
                        account.getPaymentMethodId(), "getBic", account.getValue()), accountFilter("DE2"))),
                new TradeSecurityAdvisory(TRADE.nodeAddressesBannedFromTrading(), List.of(new PaymentAccountFilter(
                        account.getPaymentMethodId(), account.getGetMethodName(), accountFilter("DE3").getValue()),
                        accountFilter("DE2"))));
    }

    // Each list changed, the order of a list changed, and an entry moved to the next list
    private static List<NodeSecurityAdvisory> changedNode() {
        List<List<String>> lists = List.of(NODE.mediators(), NODE.refundAgents(), NODE.seedNodes(), NODE.btcNodes(),
                NODE.priceRelayNodes());
        List<NodeSecurityAdvisory> changed = new ArrayList<>();
        for (int list = 0; list < lists.size(); list++) {
            List<List<String>> changedLists = new ArrayList<>(lists);
            changedLists.set(list, List.of("x.onion:9999"));
            changed.add(nodes(changedLists));
            if (list < lists.size() - 1) {
                List<List<String>> movedLists = new ArrayList<>(lists);
                List<String> next = new ArrayList<>(lists.get(list));
                next.addAll(lists.get(list + 1));
                movedLists.set(list, List.of());
                movedLists.set(list + 1, next);
                changed.add(nodes(movedLists));
            }
        }
        changed.add(nodes(List.of(List.of("m2.onion:9999", "m1.onion:9999"), NODE.refundAgents(), NODE.seedNodes(),
                NODE.btcNodes(), NODE.priceRelayNodes())));
        return changed;
    }

    private static NodeSecurityAdvisory nodes(List<List<String>> lists) {
        return new NodeSecurityAdvisory(lists.get(0), lists.get(1), lists.get(2), lists.get(3), lists.get(4));
    }

    private static List<String> describe(CanonicalSchema<?> schema) {
        return schema.getFields().stream()
                .map(field -> field.getNumber() + " " + field.getType() + " " + field.getRule())
                .toList();
    }

    private static String hex(SecurityAdvisory securityAdvisory) {
        return Hex.encode(securityAdvisory.encodeCanonical());
    }

    private static byte[] lengthDelimited(int fieldNumber, byte[] value) {
        return concat(varint(fieldNumber << 3 | 2), varint(value.length), value);
    }

    private static byte[] varint(long value) {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        while ((value & ~0x7FL) != 0) {
            outputStream.write((int) (value & 0x7F) | 0x80);
            value >>>= 7;
        }
        outputStream.write((int) value);
        return outputStream.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            outputStream.writeBytes(part);
        }
        return outputStream.toByteArray();
    }

    private static String vector(String file) {
        try (InputStream inputStream = SecurityAdvisoryEncodingTest.class.getResourceAsStream("/notices/" + file)) {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
