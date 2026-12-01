package pc.service;

import pc.service.ShellResult;

interface IPhantomAgentService {
    void destroy() = 16777114;
    ShellResult exec(String command, int timeoutMs) = 1;
}
