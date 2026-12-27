package kr.hc.phoneadb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/** 폰을 다시 켜거나 앱을 새로 깐 뒤, 전에 켜 두었으면 말풍선을 다시 띄운다. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        boolean mine = Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction());
        if (mine && Ui.prefs(c).getBoolean("on", false) && Settings.canDrawOverlays(c)) BubbleService.start(c);
    }
}
