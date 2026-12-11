#!/bin/bash

cd "$(dirname "$0")/../../../" || exit 1

version="1.10.13"

# Set BISQ_DIR as environment var to the path of your locally synced Bisq data directory e.g.
BISQ_DIR=~/Library/Application\ Support/bisq-BTC_MAINNET_Dev-full-dao-bm-node

dbDir=$BISQ_DIR/btc_mainnet/db
resDir=p2p/src/main/resources

# Only commit new TradeStatistics3Store if you plan to add it to
# [Version](../common/src/main/java/bisq/common/app/Version.java#L39) as well.
cp -aX "$dbDir/TradeStatistics3Store" "$resDir/TradeStatistics3Store_${version}_BTC_MAINNET"
cp -aX "$dbDir/AccountAgeWitnessStore" "$resDir/AccountAgeWitnessStore_${version}_BTC_MAINNET"
cp -aX "$dbDir/SignedWitnessStore" "$resDir/SignedWitnessStore_BTC_MAINNET"

# Dao data
cp -aX "$dbDir/DaoStateStore" "$resDir/DaoStateStore_BTC_MAINNET"
cp -aX "$dbDir/BurningManAccountingStore_v3" "$resDir/BurningManAccountingStore_v3_BTC_MAINNET"
cp -aX "$dbDir/BsqBlocks/." "$resDir/BsqBlocks_BTC_MAINNET/"
cp -aX "$dbDir/ProposalStore" "$resDir/ProposalStore_BTC_MAINNET"
cp -aX "$dbDir/BlindVoteStore" "$resDir/BlindVoteStore_BTC_MAINNET"
