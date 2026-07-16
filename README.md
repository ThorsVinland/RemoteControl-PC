# Remote PC Controller — Windows Server

A Java-based HTTP server that runs on Windows and receives commands 
from the Remote PC Controller mobile app over your local WiFi network.

## Features

- **HTTP Server** — Lightweight built-in Java HTTP server on PORT 5000
- **PC Controls** — Handles power off, restart, hibernate, and lock commands
- **App Launcher** — Opens Notepad, Notepad++, and Calculator on demand
- **Media & Volume** — Controls media playback and system volume via PowerShell
- **Keyboard Input** — Simulates key presses including arrow keys, function keys, and shortcuts
- **Mouse Control** — Moves the mouse, clicks, double-clicks, scrolls, and right-clicks
- **Screen Streaming** — Streams a live MJPEG feed of the desktop at up to 20 FPS
- **Wake on LAN** — Sends Magic Packets to wake up other PCs on the network
- **MAC Address API** — Provides the PC's MAC address to the mobile app for WoL support
- **Dark Theme GUI** — Clean dark-themed desktop window with activity log and connection status
- **Multi-threaded** — Handles simultaneous connections using a cached thread pool

## Requirements

- Windows OS
- Java JDK 11 or higher
- Same WiFi network as the mobile device
- Port 5000 open in Windows Firewall

## How to Run

1. Open the project in NetBeans
2. Run as Administrator (required for Robot key simulation)
3. The server window will display your PC name and IP address
4. Open the mobile app and tap "Scan Network" to discover this PC

## Firewall Setup

Run this command in CMD as Administrator to allow the app through the firewall:

netsh advfirewall firewall add rule name="PCController" dir=in action=allow protocol=TCP localport=5000

## API Endpoints

| Method | Endpoint      | Description                        |
|--------|---------------|------------------------------------|
| GET    | /ping         | Connection check → PONG:{hostname} |
| POST   | /command      | Execute a control command          |
| GET    | /stream       | MJPEG screen stream                |
| POST   | /mouse        | Mouse movement and clicks          |
| POST   | /keyboard     | Key press and text input           |
| GET    | /macaddress   | Get PC MAC address for WoL         |
| POST   | /wakeup       | Send Wake on LAN magic packet      |
| GET    | /disconnect   | Disconnect without stopping server |
| POST   | /killserver   | Stop the Java server completely    |
