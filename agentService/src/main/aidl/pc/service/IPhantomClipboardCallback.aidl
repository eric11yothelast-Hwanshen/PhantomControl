package pc.service;

oneway interface IPhantomClipboardCallback {
    void onClipboardChanged(String text, long deviceTs);
}
