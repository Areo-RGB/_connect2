#!/usr/bin/env python3
"""
Android Device Tester - Comprehensive Physical Device Testing Suite
Specialized for testing Android apps with debug log capture and automation
"""

import subprocess
import json
import time
import threading
import signal
import sys
import os
import re
from datetime import datetime
from typing import Dict, List, Optional, Tuple
from dataclasses import dataclass, asdict
import logging

@dataclass
class DeviceInfo:
    """Information about connected Android device"""
    device_id: str
    model: str
    android_version: str
    api_level: str
    manufacturer: str
    battery_level: int
    storage_info: Dict
    screen_resolution: str

@dataclass
class TestSession:
    """Test session information"""
    session_id: str
    device_id: str
    app_package: str
    start_time: datetime
    end_time: Optional[datetime] = None
    test_type: str = ""
    logs_file: str = ""
    screenshots: List[str] = None
    crash_detected: bool = False

class AndroidDeviceTester:
    def __init__(self):
        self.connected_devices = {}
        self.current_device = None
        self.test_sessions = []
        self.log_processes = {}
        self.session_start_time = None

        # Setup logging
        logging.basicConfig(
            level=logging.INFO,
            format='%(asctime)s - %(levelname)s - %(message)s',
            handlers=[
                logging.FileHandler('device_tester.log'),
                logging.StreamHandler(sys.stdout)
            ]
        )
        self.logger = logging.getLogger(__name__)

    def _run_adb_command(self, command: List[str], device_id: str = None, timeout: int = 30) -> str:
        """Execute ADB command and return output"""
        try:
            full_command = ['adb']
            if device_id:
                full_command.extend(['-s', device_id])
            full_command.extend(command)

            self.logger.debug(f"Running command: {' '.join(full_command)}")
            result = subprocess.run(
                full_command,
                capture_output=True,
                text=True,
                timeout=timeout,
                encoding='utf-8',
                errors='ignore'
            )

            if result.returncode != 0:
                self.logger.warning(f"ADB command failed: {result.stderr}")

            return result.stdout

        except subprocess.TimeoutExpired:
            self.logger.error(f"Command timed out: {' '.join(command)}")
            return ""
        except Exception as e:
            self.logger.error(f"Error running ADB command: {e}")
            return ""

    def get_connected_devices(self) -> List[str]:
        """Get list of connected Android devices"""
        try:
            result = self._run_adb_command(['devices'])
            lines = result.strip().split('\n')[1:]  # Skip header
            devices = [line.split('\t')[0] for line in lines
                      if line.strip() and 'device' in line]
            return devices
        except Exception as e:
            self.logger.error(f"Error getting connected devices: {e}")
            return []

    def get_device_info(self, device_id: str) -> Optional[DeviceInfo]:
        """Get detailed information about a specific device"""
        try:
            # Get device properties
            model = self._run_adb_command(['shell', 'getprop', 'ro.product.model'], device_id).strip()
            manufacturer = self._run_adb_command(['shell', 'getprop', 'ro.product.manufacturer'], device_id).strip()
            android_version = self._run_adb_command(['shell', 'getprop', 'ro.build.version.release'], device_id).strip()
            api_level = self._run_adb_command(['shell', 'getprop', 'ro.build.version.sdk'], device_id).strip()

            # Get battery info
            battery_output = self._run_adb_command(['shell', 'dumpsys', 'battery'], device_id)
            battery_level = self._parse_battery_level(battery_output)

            # Get storage info
            storage_output = self._run_adb_command(['shell', 'df', '/data'], device_id)
            storage_info = self._parse_storage_info(storage_output)

            # Get screen resolution
            wm_output = self._run_adb_command(['shell', 'wm', 'size'], device_id)
            screen_resolution = self._parse_screen_resolution(wm_output)

            return DeviceInfo(
                device_id=device_id,
                model=model or "Unknown",
                android_version=android_version or "Unknown",
                api_level=api_level or "Unknown",
                manufacturer=manufacturer or "Unknown",
                battery_level=battery_level,
                storage_info=storage_info,
                screen_resolution=screen_resolution or "Unknown"
            )

        except Exception as e:
            self.logger.error(f"Error getting device info for {device_id}: {e}")
            return None

    def _parse_battery_level(self, battery_output: str) -> int:
        """Parse battery level from dumpsys output"""
        try:
            for line in battery_output.split('\n'):
                if 'level:' in line:
                    return int(line.split(':')[1].strip())
        except:
            pass
        return 0

    def _parse_storage_info(self, storage_output: str) -> Dict:
        """Parse storage information from df output"""
        try:
            lines = storage_output.split('\n')
            if len(lines) >= 2:
                parts = lines[1].split()
                if len(parts) >= 4:
                    total = int(parts[1])
                    used = int(parts[2])
                    free = int(parts[3])
                    return {
                        'total_kb': total,
                        'used_kb': used,
                        'free_kb': free,
                        'usage_percent': round((used / total) * 100, 1)
                    }
        except:
            pass
        return {}

    def _parse_screen_resolution(self, wm_output: str) -> str:
        """Parse screen resolution from wm output"""
        try:
            if 'Physical size:' in wm_output:
                return wm_output.split('Physical size:')[1].strip()
        except:
            pass
        return "Unknown"

    def start_logcat_capture(self, device_id: str, app_package: str = "", log_file: str = None) -> str:
        """Start capturing logcat logs for analysis"""
        if not log_file:
            timestamp = datetime.now().strftime("%Y%m%d_%H%M%S")
            log_file = f"logcat_{device_id}_{timestamp}.log"

        try:
            # Build logcat command with appropriate filters
            logcat_command = ['logcat', '-v', 'threadtime']
            if app_package:
                logcat_command.extend(['*:s', f'{app_package}:V'])

            # Start logcat process
            with open(log_file, 'w', encoding='utf-8') as f:
                process = subprocess.Popen(
                    ['adb', '-s', device_id] + logcat_command,
                    stdout=f,
                    stderr=subprocess.STDOUT,
                    text=True,
                    encoding='utf-8',
                    errors='ignore'
                )

                self.log_processes[device_id] = process
                self.logger.info(f"Started logcat capture for {device_id} -> {log_file}")

                return log_file

        except Exception as e:
            self.logger.error(f"Error starting logcat capture: {e}")
            return ""

    def stop_logcat_capture(self, device_id: str):
        """Stop logcat capture for a device"""
        if device_id in self.log_processes:
            try:
                process = self.log_processes[device_id]
                process.terminate()
                process.wait(timeout=5)
                del self.log_processes[device_id]
                self.logger.info(f"Stopped logcat capture for {device_id}")
            except Exception as e:
                self.logger.error(f"Error stopping logcat capture: {e}")

    def start_test_session(self, device_id: str, app_package: str, test_type: str = "manual") -> TestSession:
        """Start a new test session"""
        session_id = f"session_{datetime.now().strftime('%Y%m%d_%H%M%S')}_{device_id[:8]}"

        # Start logcat capture
        logs_file = self.start_logcat_capture(device_id, app_package)

        session = TestSession(
            session_id=session_id,
            device_id=device_id,
            app_package=app_package,
            start_time=datetime.now(),
            test_type=test_type,
            logs_file=logs_file,
            screenshots=[]
        )

        self.test_sessions.append(session)
        self.session_start_time = datetime.now()

        self.logger.info(f"Started test session {session_id}")
        return session

    def end_test_session(self, session_id: str) -> Optional[TestSession]:
        """End a test session and generate summary"""
        session = None
        for s in self.test_sessions:
            if s.session_id == session_id:
                session = s
                break

        if not session:
            self.logger.error(f"Test session {session_id} not found")
            return None

        # Stop logcat capture
        self.stop_logcat_capture(session.device_id)

        session.end_time = datetime.now()
        duration = session.end_time - session.start_time

        # Analyze logs for crashes
        session.crash_detected = self._analyze_logs_for_crashes(session.logs_file)

        self.logger.info(f"Ended test session {session_id}. Duration: {duration}")
        return session

    def _analyze_logs_for_crashes(self, log_file: str) -> bool:
        """Analyze log file for crash indicators"""
        if not os.path.exists(log_file):
            return False

        try:
            with open(log_file, 'r', encoding='utf-8', errors='ignore') as f:
                content = f.read()

            crash_indicators = [
                'FATAL EXCEPTION',
                'AndroidRuntime',
                'Process crashed',
                'NullPointerException',
                'OutOfMemoryError',
                'ANR',
                'Application Not Responding'
            ]

            for indicator in crash_indicators:
                if indicator in content:
                    self.logger.warning(f"Crash indicator found: {indicator}")
                    return True

        except Exception as e:
            self.logger.error(f"Error analyzing logs for crashes: {e}")

        return False

    def capture_screenshot(self, device_id: str, filename: str = None) -> str:
        """Capture device screenshot"""
        if not filename:
            timestamp = datetime.now().strftime("%Y%m%d_%H%M%S")
            filename = f"screenshot_{device_id}_{timestamp}.png"

        try:
            # Take screenshot on device
            device_path = f"/sdcard/{filename}"
            self._run_adb_command(['shell', 'screencap', '-p', device_path], device_id)

            # Pull screenshot to local
            self._run_adb_command(['pull', device_path, filename], device_id)

            # Clean up device
            self._run_adb_command(['shell', 'rm', device_path], device_id)

            self.logger.info(f"Screenshot saved: {filename}")
            return filename

        except Exception as e:
            self.logger.error(f"Error capturing screenshot: {e}")
            return ""

    def start_screen_recording(self, device_id: str, filename: str = None, duration: int = 60) -> str:
        """Start screen recording on device"""
        if not filename:
            timestamp = datetime.now().strftime("%Y%m%d_%H%M%S")
            filename = f"screen_record_{device_id}_{timestamp}.mp4"

        try:
            device_path = f"/sdcard/{filename}"

            # Start recording
            self._run_adb_command(['shell', 'screenrecord', '--time-limit', str(duration), device_path], device_id)

            self.logger.info(f"Screen recording started: {filename}")
            return filename

        except Exception as e:
            self.logger.error(f"Error starting screen recording: {e}")
            return ""

    def pull_screen_recording(self, device_id: str, filename: str) -> str:
        """Pull screen recording from device"""
        try:
            device_path = f"/sdcard/{filename}"

            # Pull video to local
            self._run_adb_command(['pull', device_path, filename], device_id)

            # Clean up device
            self._run_adb_command(['shell', 'rm', device_path], device_id)

            self.logger.info(f"Screen recording pulled: {filename}")
            return filename

        except Exception as e:
            self.logger.error(f"Error pulling screen recording: {e}")
            return ""

    def install_apk(self, device_id: str, apk_path: str) -> bool:
        """Install APK on device"""
        try:
            result = self._run_adb_command(['install', '-r', apk_path], device_id, timeout=120)
            if 'Success' in result:
                self.logger.info(f"APK installed successfully on {device_id}")
                return True
            else:
                self.logger.error(f"APK installation failed: {result}")
                return False
        except Exception as e:
            self.logger.error(f"Error installing APK: {e}")
            return False

    def launch_app(self, device_id: str, app_package: str) -> bool:
        """Launch app on device"""
        try:
            # Launch using monkey
            result = self._run_adb_command(['shell', 'monkey', '-p', app_package, '-c',
                                           'android.intent.category.LAUNCHER', '1'], device_id)

            if 'No activities found' not in result:
                self.logger.info(f"Launched {app_package} on {device_id}")
                return True
            else:
                self.logger.error(f"Failed to launch {app_package}")
                return False

        except Exception as e:
            self.logger.error(f"Error launching app: {e}")
            return False

    def get_app_memory_usage(self, device_id: str, app_package: str) -> Dict:
        """Get memory usage information for an app"""
        try:
            # Get memory info from dumpsys meminfo
            result = self._run_adb_command(['shell', 'dumpsys', 'meminfo', app_package], device_id)

            memory_info = {}
            for line in result.split('\n'):
                if 'TOTAL:' in line:
                    parts = line.strip().split()
                    if len(parts) >= 2:
                        memory_info['total_kb'] = int(parts[1])
                elif 'Dalvik Heap:' in line:
                    parts = line.strip().split()
                    if len(parts) >= 4:
                        memory_info['dalvik_heap_kb'] = int(parts[3])
                elif 'Native Heap:' in line:
                    parts = line.strip().split()
                    if len(parts) >= 3:
                        memory_info['native_heap_kb'] = int(parts[2])

            return memory_info

        except Exception as e:
            self.logger.error(f"Error getting memory usage: {e}")
            return {}

    def generate_bug_report(self, device_id: str, filename: str = None) -> str:
        """Generate comprehensive bug report"""
        if not filename:
            timestamp = datetime.now().strftime("%Y%m%d_%H%M%S")
            filename = f"bug_report_{device_id}_{timestamp}.zip"

        try:
            # Generate bug report
            self._run_adb_command(['shell', 'bugreportz'], device_id, timeout=300)

            # Pull the generated report
            self._run_adb_command(['pull', '/sdcard/bugreport.zip', filename], device_id)

            self.logger.info(f"Bug report generated: {filename}")
            return filename

        except Exception as e:
            self.logger.error(f"Error generating bug report: {e}")
            return ""

    def cleanup(self):
        """Clean up resources and stop all processes"""
        self.logger.info("Cleaning up resources...")

        # Stop all logcat captures
        for device_id in list(self.log_processes.keys()):
            self.stop_logcat_capture(device_id)

# Signal handler for graceful shutdown
def signal_handler(signum, frame):
    """Handle shutdown signals"""
    print("\nShutting down Android Device Tester...")
    if 'tester' in globals():
        tester.cleanup()
    sys.exit(0)

if __name__ == "__main__":
    # Setup signal handlers
    signal.signal(signal.SIGINT, signal_handler)
    signal.signal(signal.SIGTERM, signal_handler)

    # Create tester instance
    tester = AndroidDeviceTester()

    print("Android Device Tester - Interactive Mode")
    print("=====================================")

    try:
        # Get connected devices
        devices = tester.get_connected_devices()
        if not devices:
            print("No connected Android devices found.")
            print("Please connect devices and enable USB debugging.")
            sys.exit(1)

        print(f"Found {len(devices)} connected device(s):")
        for i, device in enumerate(devices, 1):
            device_info = tester.get_device_info(device)
            if device_info:
                print(f"  {i}. {device_info.manufacturer} {device_info.model}")
                print(f"     Android {device_info.android_version} (API {device_info.api_level})")
                print(f"     Battery: {device_info.battery_level}%")
                print(f"     Resolution: {device_info.screen_resolution}")
                print()

        # Select device for testing
        if len(devices) > 1:
            try:
                choice = int(input("Select device number: ")) - 1
                if choice < 0 or choice >= len(devices):
                    print("Invalid selection.")
                    sys.exit(1)
                selected_device = devices[choice]
            except ValueError:
                print("Invalid input.")
                sys.exit(1)
        else:
            selected_device = devices[0]

        print(f"Using device: {selected_device}")

        # Get app package
        app_package = input("Enter app package name (e.g., com.motiondetector): ").strip()
        if not app_package:
            print("App package name is required.")
            sys.exit(1)

        # Start test session
        session = tester.start_test_session(selected_device, app_package)

        print(f"\nTest session started: {session.session_id}")
        print("Commands:")
        print("  screenshot - Take screenshot")
        print("  memory - Get memory usage")
        print("  install <apk_path> - Install APK")
        print("  launch - Launch app")
        print("  record <seconds> - Start screen recording")
        print("  quit - End session and quit")

        # Interactive command loop
        while True:
            try:
                command = input(f"\n[{selected_device[:8]}]> ").strip().lower()

                if command == 'quit':
                    break
                elif command == 'screenshot':
                    screenshot = tester.capture_screenshot(selected_device)
                    if screenshot:
                        print(f"Screenshot saved: {screenshot}")
                        session.screenshots.append(screenshot)
                elif command == 'memory':
                    memory = tester.get_app_memory_usage(selected_device, app_package)
                    if memory:
                        print(f"Memory usage: {memory}")
                elif command.startswith('install '):
                    apk_path = command[8:].strip()
                    if os.path.exists(apk_path):
                        success = tester.install_apk(selected_device, apk_path)
                        print(f"Installation {'successful' if success else 'failed'}")
                    else:
                        print(f"APK file not found: {apk_path}")
                elif command == 'launch':
                    success = tester.launch_app(selected_device, app_package)
                    print(f"Launch {'successful' if success else 'failed'}")
                elif command.startswith('record '):
                    try:
                        duration = int(command[7:])
                        recording = tester.start_screen_recording(selected_device, duration=duration)
                        if recording:
                            print(f"Recording started: {recording}")
                            time.sleep(duration + 2)  # Wait for recording to complete
                            pulled = tester.pull_screen_recording(selected_device, recording)
                            if pulled:
                                print(f"Recording saved: {pulled}")
                    except ValueError:
                        print("Invalid duration. Usage: record <seconds>")
                elif command == 'help':
                    print("Available commands: screenshot, memory, install, launch, record, quit")
                else:
                    print("Unknown command. Type 'help' for available commands.")

            except KeyboardInterrupt:
                break
            except Exception as e:
                print(f"Error executing command: {e}")

        # End test session
        ended_session = tester.end_test_session(session.session_id)
        if ended_session:
            print(f"\nTest session ended: {ended_session.session_id}")
            print(f"Duration: {ended_session.end_time - ended_session.start_time}")
            print(f"Crashes detected: {'Yes' if ended_session.crash_detected else 'No'}")
            print(f"Screenshots captured: {len(ended_session.screenshots)}")
            print(f"Log file: {ended_session.logs_file}")

    except Exception as e:
        print(f"Error: {e}")
    finally:
        tester.cleanup()