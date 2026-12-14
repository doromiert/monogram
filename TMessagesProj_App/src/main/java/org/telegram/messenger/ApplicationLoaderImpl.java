package org.telegram.messenger;

import org.telegram.messenger.regular.BuildConfig;

public class ApplicationLoaderImpl extends ApplicationLoader {
    @Override
    protected String onGetApplicationId() {
        return BuildConfig.APPLICATION_ID;
    }

    private java.lang.ref.WeakReference<org.telegram.ui.Components.UpdateAppAlertDialog> updateDialog;
    @Override public boolean isCustomUpdate() { return true; }
    @Override public boolean handlesUpdatePrompts() { return true; }
    @Override public BetaUpdate getUpdate() { return org.telegram.messenger.xmpp.MonogramUpdater.get().update(); }
    @Override public void checkUpdate(boolean force, Runnable done) { org.telegram.messenger.xmpp.MonogramUpdater.get().check(force,done); }
    @Override public void downloadUpdate() { org.telegram.messenger.xmpp.MonogramUpdater.get().download(); }
    @Override public void cancelDownloadingUpdate() { org.telegram.messenger.xmpp.MonogramUpdater.get().cancel(); }
    @Override public boolean isDownloadingUpdate() { return org.telegram.messenger.xmpp.MonogramUpdater.get().downloading(); }
    @Override public float getDownloadingUpdateProgress() { return org.telegram.messenger.xmpp.MonogramUpdater.get().progress(); }
    @Override public java.io.File getDownloadedUpdateFile() { return org.telegram.messenger.xmpp.MonogramUpdater.get().file(); }
    @Override public org.telegram.ui.IUpdateLayout takeUpdateLayout(android.app.Activity activity, android.view.ViewGroup parent) {
        return new org.telegram.ui.Components.UpdateLayout(activity,parent);
    }
    @Override public boolean showCustomUpdateAppPopup(android.content.Context context, BetaUpdate update, int account) {
        org.telegram.ui.Components.UpdateAppAlertDialog current=updateDialog==null ? null : updateDialog.get();
        if(current!=null && current.isShowing()) return false;
        org.telegram.ui.Components.UpdateAppAlertDialog dialog=new org.telegram.ui.Components.UpdateAppAlertDialog(context,update,account);
        updateDialog=new java.lang.ref.WeakReference<>(dialog);
        dialog.show();
        return true;
    }
}
