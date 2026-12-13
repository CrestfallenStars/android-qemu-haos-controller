package com.haos.ctl;

/**
 * Restricted Shizuku UserService interface (UID 2000 / shell).
 * Only executes fixed, whitelisted system-hardening actions — never arbitrary shell commands.
 */
interface IPrivilegedShellService {
    void destroy() = 16777114;
    int execAction(String action, String selfPkg, out String[] output) = 1;
}
