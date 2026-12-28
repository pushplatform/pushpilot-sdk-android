package com.pushplatform.huawei;

import android.app.Application;
import com.huawei.agconnect.config.AGConnectServicesConfig;
import com.huawei.hms.aaid.HmsInstanceId;
import com.pushplatform.sdk.AndroidChannel;

public final class Channel implements AndroidChannel {
    @Override public void start(Application app, Callback callback) {
        new Thread(() -> {
            try {
                String appId = AGConnectServicesConfig.fromContext(app).getString("client/app_id");
                if (appId == null || appId.isEmpty()) {
                    callback.failed();
                    return;
                }
                String token = HmsInstanceId.getInstance(app).getToken(appId, "HCM");
                // On older EMUI the result is delivered asynchronously to onNewToken.
                if (token != null && !token.isEmpty()) callback.token(token);
            } catch (Exception error) {
                callback.failed();
            }
        }, "pushpilot-hms-token").start();
    }
}
