package pc.service;

import pc.service.ShellResult;
import pc.service.TelemetryResult;

interface IPhantomAgentService {
    void destroy() = 16777114;
    ShellResult exec(String command, int timeoutMs) = 1;
    TelemetryResult collectTelemetry() = 2;
}
