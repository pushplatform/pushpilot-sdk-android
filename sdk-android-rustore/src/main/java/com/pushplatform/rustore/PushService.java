package com.pushplatform.rustore;

import com.pushplatform.sdk.PushPlatform;
import ru.rustore.sdk.pushclient.messaging.service.RuStoreMessagingService;
import ru.rustore.sdk.pushclient.messaging.model.RemoteMessage;

public final class PushService extends RuStoreMessagingService {
    @Override public void onNewToken(String token) {
        if (token != null) PushPlatform.Companion.getInstance().channelToken("rustore", token);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        if (message == null) return;
        PushPlatform.Companion.getInstance().channelMessage(getApplicationContext(),
            "rustore", message.getData());
    }
}
