package com.ansonliu.navfit99;

final class Session {
    final String redisKey;
    final String dodId;
    final String commonName;

    Session(String redisKey, String dodId, String commonName) {
        this.redisKey = redisKey;
        this.dodId = dodId;
        this.commonName = commonName;
    }
}
