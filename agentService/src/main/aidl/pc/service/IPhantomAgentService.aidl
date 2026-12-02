package pc.service;

import pc.service.ClipboardResult;
import pc.service.IPhantomClipboardCallback;
import pc.service.ShellResult;
import pc.service.TelemetryResult;

interface IPhantomAgentService {
    void destroy() = 16777114;
    ShellResult exec(String command, int timeoutMs) = 1;
    TelemetryResult collectTelemetry() = 2;
    void setClipboardListener(IPhantomClipboardCallback cb) = 3;
    ClipboardResult setClipboard(String text) = 4;
    ClipboardResult getClipboard() = 5;
}
