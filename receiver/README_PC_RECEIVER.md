# S!pad PC Receiver v2.0

Turn your Android phone into a low-latency Wi-Fi **Xbox 360**, **DualShock 4**, or **Keyboard & Mouse** controller for PC games.

## Quick Setup (Windows)

1. Install **Python 3** (check **"Add Python to PATH"** during setup).
2. Double-click **`Start_Spad_Receiver_Windows.bat`** (it automatically installs `vgamepad` and opens the S!pad PC Receiver desktop window).
   - If Windows Firewall asks for permission, allow **Private networks** so your phone can connect over Wi-Fi.
   - For Xbox 360 / DualShock 4 controller emulation in PC games (Steam, Xbox App, GTA, FIFA, Forza), ensure the **ViGEmBus** driver is installed (automatically bundled with `vgamepad` on most Windows PCs).
   - No driver? Select **Keyboard & Mouse** right inside the receiver window — works immediately with zero extra drivers!
3. Open **S!pad** on your phone on the **same Wi-Fi network**, tap the top connection pill (or **Settings → PC Wi-Fi**), and tap your PC in the auto-discovered list.

## macOS / Linux

```bash
chmod +x start_spad_receiver_mac_linux.sh
./start_spad_receiver_mac_linux.sh
```

## CLI Options

```bash
python spad_pc_receiver.py --port 5150 --mode xbox360
python spad_pc_receiver.py --nogui
```

## Troubleshooting

- **PC doesn't appear automatically?** Make sure your phone and PC are on the same Wi-Fi, allow Python through Windows Firewall (UDP ports `5150` and `5151`), or type the IP address shown in the PC Receiver directly into the phone app.
- **No phone vibration?** Make sure **PC Game Rumble** is enabled in the S!pad PC Wi-Fi tab and test it using **Test Phone Rumble** in the PC Receiver window.
