package de.adis.ai;
interface IControlShell {
    String run(String script, int timeoutSeconds) = 0;
    void destroy() = 16777114;
}
