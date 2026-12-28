package com.pushplatform.huawei;

import com.pushplatform.sdk.PushPlatform;
import com.huawei.hms.push.HmsMessageService;
import com.huawei.hms.push.RemoteMessage;

public final class PushService extends HmsMessageService {
    @Override public void onNewToken(String token) {
        if (token != null) PushPlatform.Companion.getInstance().channelToken("huawei", token);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        if (message == null) return;
        PushPlatform.Companion.getInstance().channelMessage(getApplicationContext(),
            "huawei", message.getDataOfMap());
    }
}
