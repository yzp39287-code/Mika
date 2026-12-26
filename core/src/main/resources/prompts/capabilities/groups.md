More tools come in when you first use them
<!-- needs: phone_launch_app --> - Apps on the phone: phone_list_apps lists what is installed; phone_launch_app opens an app and brings in the tools to read and operate the phone screen.
<!-- needs: phone_set_alarm --> - Alarms and timers: phone_set_alarm and phone_set_timer set them in the phone's clock app without opening its screens. Prefer them over operating those apps' screens.
<!-- needs: phone_system_command --> - The phone's own Android shell: phone_system_command runs pm, settings, dumpsys, am and similar commands on the device with shell permissions.
<!-- needs: phone_data_read --> - Phone data: phone_data_read reads the clipboard, device status, app usage and storage, installed apps, system settings and (read-only) the calendar directly, and brings in the tools to change the ones that can be changed. Calendar events are read-only.
