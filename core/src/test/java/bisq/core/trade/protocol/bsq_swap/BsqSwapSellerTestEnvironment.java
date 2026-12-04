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

package bisq.core.trade.protocol.bsq_swap;

import bisq.core.btc.listeners.TxConfidenceListener;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.DaoFacade;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.filter.FilterPolicyService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferPayloadBase;
import bisq.core.offer.OpenOfferManager;
import bisq.core.provider.fee.FeeService;
import bisq.core.trade.bsq_swap.BsqSwapCalculation;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapFinalizeTxRequest;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapFinalizedTxMessage;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapTxInputsMessage;
import bisq.core.trade.protocol.bsq_swap.messages.BuyersBsqSwapRequest;
import bisq.core.trade.TradeFeeFactory;

import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendDirectMessageListener;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.proto.network.NetworkEnvelope;
import bisq.common.util.Tuple2;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.InsufficientMoneyException;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.SegwitAddress;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.core.TransactionWitness;
import org.bitcoinj.crypto.TransactionSignature;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;
import org.bitcoinj.script.ScriptPattern;

import java.security.PublicKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The node of a BTC seller in a BSQ swap, with fake wallets, DAO state and P2P network, and a buyer who holds
 * confirmed BSQ outputs. The wallets keep a list of transactions. A swap transaction that the buyer publishes reaches
 * them with the transaction ID it has on the chain, and spends the seller's BTC outputs, so that the seller selects
 * other outputs for a later swap, as its wallet does once it has seen the transaction.
 */
class BsqSwapSellerTestEnvironment {
    static final NetworkParameters PARAMS = MainNetParams.get();
    static final String OFFER_ID = "bsq-swap-offer";
    static final NodeAddress SELLER = new NodeAddress("seller.onion", 9999);
    static final NodeAddress BUYER = new NodeAddress("buyer.onion", 9999);
    static final Coin TRADE_AMOUNT = Coin.valueOf(1_000_000);
    // The price of BSQ in BTC: 0.00004 BTC
    static final long PRICE = 4_000;
    static final long TX_FEE_PER_VBYTE = 10;
    private static final long SELLERS_OUTPUT_VALUE = 10_000_000;
    static final int NUM_SELLERS_OUTPUTS = 5;

    final long makerFee;
    final long takerFee;
    final long bsqTradeAmount;
    final ECKey buyersKey = new ECKey();
    private final ECKey sellersKey = new ECKey();
    final Offer offer = mock(Offer.class);
    // The peer signs its messages with this key, and its pub key ring holds it
    final PublicKey peersSignaturePubKey = Sig.generateKeyPair().getPublic();
    final PubKeyRing pubKeyRing = mock(PubKeyRing.class);
    final KeyRing keyRing = mock(KeyRing.class);
    final BtcWalletService btcWalletService = mock(BtcWalletService.class);
    final BsqWalletService bsqWalletService = mock(BsqWalletService.class);
    final TradeWalletService tradeWalletService = mock(TradeWalletService.class);
    final DaoFacade daoFacade = mock(DaoFacade.class);
    final P2PService p2PService = mock(P2PService.class);
    final FeeService feeService = mock(FeeService.class);
    final Provider provider = mock(Provider.class);
    final List<BsqSwapFinalizeTxRequest> sentRequests = new ArrayList<>();
    // Runs when we send a signed tx to the buyer, before the message arrives
    final List<Runnable> atSend = new ArrayList<>();

    private final List<TransactionOutput> sellersOutputs = new ArrayList<>();
    private final Set<String> spentOutpoints = new HashSet<>();
    private final Map<TxOutputKey, TransactionOutput> buyersBsqOutputs = new HashMap<>();
    private final List<Transaction> walletTxs = new ArrayList<>();
    private final List<TxConfidenceListener> txConfidenceListeners = new ArrayList<>();
    private final String buyersBtcAddress = SegwitAddress.fromKey(PARAMS, new ECKey()).toString();
    private final String buyersBsqChangeAddress = SegwitAddress.fromKey(PARAMS, new ECKey()).toString();
    private Address sellersBsqAddress = SegwitAddress.fromKey(PARAMS, new ECKey());

    BsqSwapSellerTestEnvironment(boolean sellOffer) {
        Context.propagate(new Context(PARAMS));
        makerFee = TradeFeeFactory.getMakerFee(false, TRADE_AMOUNT).value;
        takerFee = TradeFeeFactory.getTakerFee(false, TRADE_AMOUNT).value;
        bsqTradeAmount = BsqSwapCalculation.getBsqTradeAmount(
                Price.valueOf("BSQ", PRICE).getVolumeByAmount(TRADE_AMOUNT)).value;
        for (int i = 0; i < NUM_SELLERS_OUTPUTS; i++) {
            sellersOutputs.add(parentTx(ScriptBuilder.createP2WPKHOutputScript(sellersKey), SELLERS_OUTPUT_VALUE)
                    .getOutput(0));
        }

        when(pubKeyRing.getSignaturePubKey()).thenReturn(peersSignaturePubKey);
        when(keyRing.getPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getShortId()).thenReturn(OFFER_ID);
        when(offer.getCurrencyCode()).thenReturn("BSQ");
        when(offer.getFixedPrice()).thenReturn(PRICE);
        when(offer.getPubKeyRing()).thenReturn(pubKeyRing);
        when(offer.getMakerNodeAddress()).thenReturn(sellOffer ? SELLER : BUYER);
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.isSellOffer()).thenReturn(sellOffer);
        when(offer.isBuyOffer()).thenReturn(!sellOffer);
        when(offer.getAmount()).thenReturn(TRADE_AMOUNT);
        when(offer.getMinAmount()).thenReturn(TRADE_AMOUNT);
        when(offer.isMyOffer(keyRing)).thenReturn(sellOffer);
        when(offer.getOfferPayloadBase()).thenReturn(mock(OfferPayloadBase.class));

        setUpBtcWallet();
        setUpBsqWallet();
        setUpTradeWallet();
        setUpDao();
        setUpP2P();

        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(TX_FEE_PER_VBYTE));
        when(provider.getBtcWalletService()).thenReturn(btcWalletService);
        when(provider.getBsqWalletService()).thenReturn(bsqWalletService);
        when(provider.getTradeWalletService()).thenReturn(tradeWalletService);
        when(provider.getDaoFacade()).thenReturn(daoFacade);
        when(provider.getP2PService()).thenReturn(p2PService);
        when(provider.getFeeService()).thenReturn(feeService);
        when(provider.getFilterPolicyService()).thenReturn(mock(FilterPolicyService.class));
        when(provider.getKeyRing()).thenReturn(keyRing);
        WalletsManager walletsManager = mock(WalletsManager.class);
        when(walletsManager.maybePublishBsqSwapTx(any(), any())).thenReturn(true);
        when(provider.getWalletsManager()).thenReturn(walletsManager);
    }

    void useOpenOfferManager(OpenOfferManager openOfferManager) {
        when(provider.getOpenOfferManager()).thenReturn(openOfferManager);
    }

    // A confirmed BSQ output of the buyer which covers the BSQ of a swap in which the buyer pays the given trade fee
    RawTransactionInput newBuyersBsqInput(boolean legacy, long buyersTradeFee) {
        long value = BsqSwapCalculation.getBuyersBsqInputValue(bsqTradeAmount, buyersTradeFee).value;
        Script script = legacy ?
                ScriptBuilder.createP2PKHOutputScript(buyersKey) :
                ScriptBuilder.createP2WPKHOutputScript(buyersKey);
        TransactionOutput output = parentTx(script, value).getOutput(0);
        buyersBsqOutputs.put(key(output.getParentTransactionHash(), output.getIndex()), output);
        return new RawTransactionInput(new Transaction(PARAMS).addInput(output));
    }

    // The message of a maker who buys BTC, to us as taker
    BsqSwapTxInputsMessage txInputsMessage(RawTransactionInput buyersInput) {
        return new BsqSwapTxInputsMessage(OFFER_ID,
                BUYER,
                List.of(buyersInput),
                0,
                buyersBtcAddress,
                buyersBsqChangeAddress);
    }

    // The request of a taker who buys BTC, to us as maker
    BuyersBsqSwapRequest buyersBsqSwapRequest(RawTransactionInput buyersInput) {
        return new BuyersBsqSwapRequest(OFFER_ID,
                BUYER,
                pubKeyRing,
                TRADE_AMOUNT.value,
                TX_FEE_PER_VBYTE,
                makerFee,
                takerFee,
                System.currentTimeMillis(),
                List.of(buyersInput),
                0,
                buyersBtcAddress,
                buyersBsqChangeAddress);
    }

    DecryptedMessageWithPubKey fromBuyer(NetworkEnvelope message) {
        return new DecryptedMessageWithPubKey(message, peersSignaturePubKey);
    }

    // The number of our BTC outputs which txs in our wallet spend
    long numSellersOutputsSpent() {
        return sellersOutputs.stream()
                .filter(output -> spentOutpoints.contains(output.getOutPointFor().toString()))
                .count();
    }

    // The number of txs for which our wallet has a confidence listener
    long numWatchedTxs() {
        return txConfidenceListeners.size();
    }

    Transaction lastSentTx() {
        return new Transaction(PARAMS, sentRequests.get(sentRequests.size() - 1).getTx());
    }

    DecryptedMessageWithPubKey finalizedMessage(Transaction transaction) {
        return fromBuyer(new BsqSwapFinalizedTxMessage(OFFER_ID, BUYER, transaction.bitcoinSerialize()));
    }

    // The buyer signs its inputs of the tx we signed, with the given key
    Transaction buyerSigns(Transaction sellersTx, ECKey key) {
        Transaction tx = new Transaction(PARAMS, sellersTx.bitcoinSerialize());
        for (TransactionInput input : tx.getInputs()) {
            TransactionOutput spent = buyersBsqOutputs.get(key(input.getOutpoint().getHash(),
                    input.getOutpoint().getIndex()));
            if (spent == null) {
                continue;
            }
            int index = input.getIndex();
            if (ScriptPattern.isP2PKH(spent.getScriptPubKey())) {
                TransactionSignature signature = tx.calculateSignature(index,
                        key,
                        spent.getScriptPubKey(),
                        Transaction.SigHash.ALL,
                        false);
                input.setScriptSig(ScriptBuilder.createInputScript(signature, key));
            } else {
                input.setWitness(p2wpkhWitness(tx, index, key, spent.getValue()));
            }
        }
        return tx;
    }

    // Our wallets receive the tx from the network. Like a bitcoinj wallet, they keep the first tx with a tx ID which
    // they see and update its confidence.
    void walletsReceive(Transaction tx, TransactionConfidence.ConfidenceType confidenceType) {
        Transaction walletTx = findWalletTx(tx.getTxId().toString()).orElseGet(() -> {
            Transaction newTx = new Transaction(PARAMS, tx.bitcoinSerialize());
            walletTxs.add(newTx);
            newTx.getInputs().forEach(input -> spentOutpoints.add(input.getOutpoint().toString()));
            return newTx;
        });
        walletTx.getConfidence().setConfidenceType(confidenceType);
        List.copyOf(txConfidenceListeners).stream()
                .filter(listener -> walletTx.getTxId().toString().equals(listener.getTxId()))
                .forEach(listener -> listener.onTransactionConfidenceChanged(walletTx.getConfidence()));
    }

    // The tx with the witness of another key for the input at the given index
    static Transaction withForeignWitness(Transaction tx, int index) {
        Transaction copy = new Transaction(PARAMS, tx.bitcoinSerialize());
        copy.getInput(index).setWitness(p2wpkhWitness(copy, index, new ECKey(), Coin.ZERO));
        return copy;
    }

    static Transaction withoutWitnesses(Transaction tx) {
        Transaction copy = new Transaction(PARAMS, tx.bitcoinSerialize());
        copy.getInputs().forEach(input -> input.setWitness(TransactionWitness.EMPTY));
        return new Transaction(PARAMS, copy.bitcoinSerialize());
    }

    private void setUpBtcWallet() {
        when(btcWalletService.getParams()).thenReturn(PARAMS);
        when(btcWalletService.getTransaction(any(Sha256Hash.class))).thenAnswer(invocation ->
                findWalletTx(invocation.getArgument(0).toString()).orElse(null));
        when(btcWalletService.getTxFromSerializedTx(any()))
                .thenAnswer(invocation -> new Transaction(PARAMS, invocation.getArgument(0)));
        try {
            when(btcWalletService.getInputsAndChange(any(), any())).thenAnswer(invocation -> {
                Coin required = invocation.getArgument(0);
                TransactionOutput output = sellersOutputs.stream()
                        .filter(o -> !spentOutpoints.contains(o.getOutPointFor().toString()))
                        .findFirst()
                        .orElseThrow(() -> new InsufficientMoneyException(required));
                RawTransactionInput input = new RawTransactionInput(new Transaction(PARAMS).addInput(output));
                return new Tuple2<>(List.of(input), output.getValue().subtract(required));
            });
        } catch (InsufficientMoneyException e) {
            throw new IllegalStateException(e);
        }
        when(btcWalletService.getFreshAddressEntry()).thenAnswer(invocation -> {
            AddressEntry addressEntry = mock(AddressEntry.class);
            when(addressEntry.getAddressString()).thenReturn(SegwitAddress.fromKey(PARAMS, new ECKey()).toString());
            return addressEntry;
        });
    }

    private void setUpBsqWallet() {
        when(bsqWalletService.getParams()).thenReturn(PARAMS);
        when(bsqWalletService.getTxFromSerializedTx(any()))
                .thenAnswer(invocation -> new Transaction(PARAMS, invocation.getArgument(0)));
        // Like the BSQ wallet, an address stays unused until a tx pays to it
        when(bsqWalletService.getUnusedAddress()).thenAnswer(invocation -> {
            if (walletTxs.stream().anyMatch(tx -> paysTo(tx, sellersBsqAddress))) {
                sellersBsqAddress = SegwitAddress.fromKey(PARAMS, new ECKey());
            }
            return sellersBsqAddress;
        });
        when(bsqWalletService.getConfidenceForTxId(any())).thenAnswer(invocation ->
                findWalletTx(invocation.getArgument(0)).map(Transaction::getConfidence).orElse(null));
        when(bsqWalletService.getTransaction(anyString())).thenAnswer(invocation ->
                findWalletTx(invocation.getArgument(0)).orElse(null));
        when(bsqWalletService.getTransaction(any(Sha256Hash.class))).thenAnswer(invocation ->
                findWalletTx(invocation.getArgument(0).toString()).orElse(null));
        doAnswer(invocation -> txConfidenceListeners.add(invocation.getArgument(0)))
                .when(bsqWalletService).addTxConfidenceListener(any());
        doAnswer(invocation -> txConfidenceListeners.remove(invocation.getArgument(0)))
                .when(bsqWalletService).removeTxConfidenceListener(any());
    }

    // Builds the tx as TradeWalletService.sellerBuildBsqSwapTx does, and signs our inputs as the BTC wallet does
    private void setUpTradeWallet() {
        when(tradeWalletService.getWalletTx(any())).thenAnswer(invocation ->
                btcWalletService.getTransaction(invocation.<Sha256Hash>getArgument(0)));
        try {
            when(tradeWalletService.sellerBuildBsqSwapTx(any(), any(), any(), any(), any(), any(), any(), any(),
                    any(), any())).thenAnswer(invocation -> {
                Transaction tx = new Transaction(PARAMS);
                List<RawTransactionInput> buyersInputs = invocation.getArgument(0);
                List<RawTransactionInput> sellersInputs = invocation.getArgument(1);
                buyersInputs.forEach(input -> tx.addInput(connectedOutput(input)));
                sellersInputs.forEach(input -> tx.addInput(connectedOutput(input)));
                tx.addOutput(invocation.getArgument(2), Address.fromString(PARAMS, invocation.getArgument(3)));
                Coin buyersBsqChange = invocation.getArgument(4);
                if (buyersBsqChange != null && buyersBsqChange.isPositive()) {
                    tx.addOutput(buyersBsqChange, Address.fromString(PARAMS, invocation.getArgument(5)));
                }
                tx.addOutput(invocation.getArgument(6), Address.fromString(PARAMS, invocation.getArgument(7)));
                Coin sellersBtcChange = invocation.getArgument(8);
                if (sellersBtcChange != null && sellersBtcChange.isPositive()) {
                    tx.addOutput(sellersBtcChange, Address.fromString(PARAMS, invocation.getArgument(9)));
                }
                return tx;
            });
            doAnswer(invocation -> {
                Transaction tx = invocation.getArgument(0);
                List<TransactionInput> myInputs = invocation.getArgument(1);
                for (TransactionInput input : myInputs) {
                    int index = input.getIndex();
                    TransactionOutput spent = Objects.requireNonNull(input.getConnectedOutput());
                    input.setWitness(p2wpkhWitness(tx, index, sellersKey, spent.getValue()));
                }
                return null;
            }).when(tradeWalletService).signBsqSwapTransaction(any(), any());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void setUpDao() {
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        when(daoFacade.getUnspentTxOutputValue(any())).thenAnswer(invocation -> {
            TransactionOutput output = buyersBsqOutputs.get(invocation.<TxOutputKey>getArgument(0));
            return output != null ? output.getValue().value : 0L;
        });
        when(daoFacade.isTxOutputSpendable(any())).thenAnswer(invocation ->
                buyersBsqOutputs.containsKey(invocation.<TxOutputKey>getArgument(0)));
        when(daoFacade.isUnspentTxOutput(any())).thenAnswer(invocation ->
                buyersBsqOutputs.containsKey(invocation.<TxOutputKey>getArgument(0)));
    }

    private void setUpP2P() {
        when(p2PService.getAddress()).thenReturn(SELLER);
        when(p2PService.getMailboxMessageService()).thenReturn(mock(MailboxMessageService.class));
        doAnswer(invocation -> {
            if (invocation.getArgument(2) instanceof BsqSwapFinalizeTxRequest) {
                List.copyOf(atSend).forEach(Runnable::run);
                sentRequests.add(invocation.getArgument(2));
            }
            ((SendDirectMessageListener) invocation.getArgument(3)).onArrived();
            return null;
        }).when(p2PService).sendEncryptedDirectMessage(any(), any(), any(), any());
    }

    private java.util.Optional<Transaction> findWalletTx(String txId) {
        return walletTxs.stream().filter(tx -> tx.getTxId().toString().equals(txId)).findFirst();
    }

    private static boolean paysTo(Transaction tx, Address address) {
        return tx.getOutputs().stream()
                .anyMatch(output -> address.equals(output.getScriptPubKey().getToAddress(PARAMS)));
    }

    private static TransactionOutput connectedOutput(RawTransactionInput input) {
        return new Transaction(PARAMS, input.parentTransaction).getOutput(input.index);
    }

    private static TxOutputKey key(Sha256Hash txId, long index) {
        return new TxOutputKey(txId.toString(), (int) index);
    }

    private static Transaction parentTx(Script outputScript, long value) {
        Transaction parentTx = new Transaction(PARAMS);
        TransactionInput parentInput = parentTx.addInput(Sha256Hash.of(new ECKey().getPubKey()),
                0,
                ScriptBuilder.createEmpty());
        TransactionWitness parentWitness = new TransactionWitness(2);
        parentWitness.setPush(0, new byte[]{1});
        parentWitness.setPush(1, new byte[]{2});
        parentInput.setWitness(parentWitness);
        parentTx.addOutput(Coin.valueOf(value), outputScript);
        return new Transaction(PARAMS, parentTx.bitcoinSerialize());
    }

    private static TransactionWitness p2wpkhWitness(Transaction tx, int index, ECKey key, Coin value) {
        TransactionSignature signature = tx.calculateWitnessSignature(index,
                key,
                ScriptBuilder.createP2PKHOutputScript(key),
                value,
                Transaction.SigHash.ALL,
                false);
        return TransactionWitness.redeemP2WPKH(signature, key);
    }
}
