@echo off
rem Starts the Swish Security Demo backend on this computer's private Wi-Fi address (TLS, same-subnet clients only).
node "%~dp0backend\start-lan.mjs" %*
