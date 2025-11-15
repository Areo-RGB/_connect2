#!/usr/bin/env python3
"""
UI Automator Script for Android App Flow Mapping
Generates comprehensive app flow map with button coordinates and UI element details
"""

import subprocess
import json
import xml.etree.ElementTree as ET
from typing import Dict, List, Tuple
import re
import os

class UIAutomatorMapper:
    def __init__(self, package_name: str = "com.motiondetector"):
        self.package_name = package_name
        self.devices = self._get_connected_devices()
        self.current_device = self.devices[0] if self.devices else None

    def _get_connected_devices(self) -> List[str]:
        """Get list of connected Android devices"""
        try:
            result = subprocess.run(['adb', 'devices'], capture_output=True, text=True)
            lines = result.stdout.strip().split('\n')[1:]  # Skip first line
            devices = [line.split('\t')[0] for line in lines if line.strip() and 'device' in line]
            return devices
        except Exception as e:
            print(f"Error getting devices: {e}")
            return []

    def _run_adb_command(self, command: List[str]) -> str:
        """Execute ADB command and return output"""
        if self.current_device:
            full_command = ['adb', '-s', self.current_device] + command
        else:
            full_command = ['adb'] + command

        try:
            result = subprocess.run(full_command, capture_output=True, text=True, timeout=30)
            return result.stdout
        except Exception as e:
            print(f"Error running command {' '.join(full_command)}: {e}")
            return ""

    def get_app_ui_dump(self) -> str:
        """Get current UI dump of the app"""
        dump_command = ['shell', 'uiautomator', 'dump']
        self._run_adb_command(dump_command)

        pull_command = ['shell', 'cat', '/sdcard/window_dump.xml']
        return self._run_adb_command(pull_command)

    def parse_ui_dump(self, ui_xml: str) -> Dict:
        """Parse UI dump XML and extract interactive elements"""
        try:
            root = ET.fromstring(ui_xml)

            screens = []

            # Parse main screen elements
            screen_info = self._parse_screen_elements(root)
            screens.append(screen_info)

            return {
                'package': self.package_name,
                'screens': screens,
                'total_elements': len(screen_info['elements'])
            }

        except ET.ParseError as e:
            print(f"Error parsing UI XML: {e}")
            return {'error': 'Failed to parse UI dump'}

    def _parse_screen_elements(self, node, depth=0) -> Dict:
        """Parse interactive elements from UI node"""
        elements = []

        # Check if current node is interactive
        element_info = self._extract_element_info(node)
        if element_info:
            elements.append(element_info)

        # Recursively parse child nodes
        for child in node:
            child_elements = self._parse_screen_elements(child, depth + 1)
            elements.extend(child_elements)

        return {
            'elements': elements,
            'hierarchy_depth': depth
        }

    def _extract_element_info(self, node) -> Dict:
        """Extract relevant information from UI element"""
        bounds = node.get('bounds', '')
        text = node.get('text', '')
        resource_id = node.get('resource-id', '')
        content_desc = node.get('content-desc', '')
        clickable = node.get('clickable', 'false') == 'true'
        enabled = node.get('enabled', 'true') == 'true'
        class_name = node.get('class', '')

        # Only include interactive elements
        if not (clickable or text or resource_id or content_desc):
            return None

        # Extract coordinates from bounds (e.g., "[0,135][1080,216]")
        coords = self._parse_bounds(bounds)

        element_type = self._determine_element_type(class_name, text, resource_id)

        return {
            'type': element_type,
            'class': class_name,
            'text': text,
            'resource_id': resource_id,
            'content_description': content_desc,
            'coordinates': coords,
            'clickable': clickable,
            'enabled': enabled,
            'bounds': bounds
        }

    def _parse_bounds(self, bounds: str) -> Dict:
        """Parse bounds string to extract coordinates"""
        if not bounds or not bounds.startswith('['):
            return {}

        try:
            # Parse bounds like "[0,135][1080,216]"
            matches = re.findall(r'\[(\d+),(\d+)\]', bounds)
            if len(matches) >= 2:
                x1, y1 = map(int, matches[0])
                x2, y2 = map(int, matches[1])

                return {
                    'top_left': {'x': x1, 'y': y1},
                    'bottom_right': {'x': x2, 'y': y2},
                    'center': {'x': (x1 + x2) // 2, 'y': (y1 + y2) // 2},
                    'width': x2 - x1,
                    'height': y2 - y1
                }
        except Exception:
            pass

        return {}

    def _determine_element_type(self, class_name: str, text: str, resource_id: str) -> str:
        """Determine the type of UI element"""
        class_lower = class_name.lower()
        text_lower = text.lower()
        resource_lower = resource_id.lower()

        if 'button' in class_lower or 'button' in resource_lower:
            return 'button'
        elif 'seekbar' in class_lower or 'slider' in resource_lower:
            return 'slider'
        elif 'spinner' in class_lower or 'dropdown' in resource_lower:
            return 'dropdown'
        elif 'edittext' in class_lower:
            return 'text_input'
        elif 'checkbox' in class_lower:
            return 'checkbox'
        elif 'switch' in class_lower:
            return 'switch'
        elif 'textview' in class_lower:
            return 'text'
        elif 'image' in class_lower:
            return 'image'
        elif 'view' in class_lower:
            return 'view'
        else:
            return 'unknown'

    def launch_app(self) -> bool:
        """Launch the target app"""
        launch_command = ['shell', 'monkey', '-p', self.package_name, '-c', 'android.intent.category.LAUNCHER', '1']
        result = self._run_adb_command(launch_command)
        return 'No activities found' not in result

    def generate_app_flow_map(self) -> Dict:
        """Generate complete app flow map"""
        if not self.current_device:
            return {'error': 'No connected devices found'}

        # Launch app
        print("Launching app...")
        if not self.launch_app():
            return {'error': f'Failed to launch {self.package_name}'}

        # Wait for app to load
        import time
        time.sleep(3)

        # Get UI dump
        print("Getting UI dump...")
        ui_xml = self.get_app_ui_dump()

        if not ui_xml:
            return {'error': 'Failed to get UI dump'}

        # Parse UI
        print("Parsing UI structure...")
        app_structure = self.parse_ui_dump(ui_xml)

        return app_structure

    def save_app_flow_map(self, app_data: Dict, filename: str = "app_flow_map.json"):
        """Save app flow map to JSON file"""
        try:
            with open(filename, 'w', encoding='utf-8') as f:
                json.dump(app_data, f, indent=2, ensure_ascii=False)
            print(f"App flow map saved to {filename}")
        except Exception as e:
            print(f"Error saving app flow map: {e}")

def main():
    """Main function to run app flow mapping"""
    print("🔍 Android App Flow Mapper")
    print("=" * 50)

    # Initialize mapper
    mapper = UIAutomatorMapper("com.motiondetector")

    if not mapper.devices:
        print("❌ No connected devices found. Please connect your Android device.")
        return

    print(f"📱 Connected to device: {mapper.current_device}")

    # Generate app flow map
    app_flow_data = mapper.generate_app_flow_map()

    if 'error' in app_flow_data:
        print(f"❌ Error: {app_flow_data['error']}")
        return

    # Save results
    mapper.save_app_flow_map(app_flow_data)

    # Print summary
    print("\n📊 App Flow Analysis Complete:")
    print(f"   Package: {app_flow_data['package']}")
    print(f"   Total Interactive Elements: {app_flow_data['total_elements']}")

    if app_flow_data.get('screens'):
        screen = app_flow_data['screens'][0]
        print(f"   Screen Elements: {len(screen['elements'])}")

        # Print button details
        buttons = [e for e in screen['elements'] if e['type'] == 'button']
        if buttons:
            print(f"\n🔘 Buttons Found ({len(buttons)}):")
            for i, button in enumerate(buttons[:10], 1):  # Show first 10
                coords = button.get('coordinates', {})
                center = coords.get('center', {})
                print(f"   {i}. {button.get('text', 'No Text')} - Center: ({center.get('x', 0)}, {center.get('y', 0)})")

        # Print other interactive elements
        other_elements = [e for e in screen['elements'] if e['type'] in ['slider', 'dropdown', 'text_input']]
        if other_elements:
            print(f"\n🎛️  Other Interactive Elements ({len(other_elements)}):")
            for element in other_elements:
                coords = element.get('coordinates', {})
                center = coords.get('center', {})
                print(f"   • {element['type'].title()}: {element.get('text', element.get('resource_id', 'No ID'))} - Center: ({center.get('x', 0)}, {center.get('y', 0)})")

if __name__ == "__main__":
    main()