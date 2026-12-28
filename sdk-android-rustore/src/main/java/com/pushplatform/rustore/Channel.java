package com.pushplatform.rustore;

import android.app.Application;
import android.content.pm.PackageManager;
import com.pushplatform.sdk.AndroidChannel;
import ru.rustore.sdk.pushclient.RuStorePushClient;

public final class Channel implements AndroidChannel {
    private static boolean initialized;

    @Override public void start(Application app, Callback callback) {
        try {
            synchronized (Channel.class) {
                if (!initialized) {
                    String project = app.getPackageManager()
                        .getApplicationInfo(app.getPackageName(), PackageManager.GET_META_DATA)
                        .metaData.getString("com.pushplatform.rustore.project_id");
                    if (project == null || project.trim().isEmpty()) {
                        callback.failed();
                        return;
                    }
                    RuStorePushClient.INSTANCE.init(app, project);
                    initialized = true;
                }
            }
            RuStorePushClient.INSTANCE.getToken()
                .addOnSuccessListener(callback::token)
                .addOnFailureListener(error -> callback.failed());
        } catch (Exception e) {
            callback.failed();
        }
    }
}
