#!/usr/bin/env python3
"""
Advanced App Flow Analyzer for Android Motion Detector App
Creates comprehensive flow map with coordinates and navigation patterns
"""

import json
import xml.etree.ElementTree as ET
from typing import Dict, List, Tuple, Optional
import re
import time
import subprocess
from dataclasses import dataclass, asdict

@dataclass
class UIElement:
    """Represents a UI element with coordinates and properties"""
    type: str
    class_name: str
    text: str
    resource_id: str
    content_desc: str
    coordinates: Dict
    clickable: bool
    enabled: bool
    bounds: str
    element_id: str = ""

@dataclass
class Screen:
    """Represents an app screen with its elements"""
    screen_name: str
    elements: List[UIElement]
    activity_name: Optional[str] = None

class AppFlowAnalyzer:
    def __init__(self, package_name: str = "com.motiondetector"):
        self.package_name = package_name
        self.device = self._get_device()
        self.screens = []
        self.navigation_flows = []

    def _get_device(self) -> str:
        """Get the first connected Android device"""
        try:
            result = subprocess.run(['adb', 'devices'], capture_output=True, text=True)
            lines = result.stdout.strip().split('\n')[1:]
            devices = [line.split('\t')[0] for line in lines if line.strip() and 'device' in line]
            return devices[0] if devices else ""
        except Exception as e:
            print(f"Error getting devices: {e}")
            return ""

    def _run_adb(self, command: List[str]) -> str:
        """Execute ADB command"""
        full_command = ['adb', '-s', self.device] + command if self.device else ['adb'] + command
        try:
            result = subprocess.run(full_command, capture_output=True, text=True, timeout=30)
            return result.stdout
        except Exception as e:
            print(f"Error running {' '.join(full_command)}: {e}")
            return ""

    def get_current_screen_info(self) -> Dict:
        """Get current screen information and UI dump"""
        # Get UI dump
        self._run_adb(['shell', 'uiautomator', 'dump'])
        ui_xml = self._run_adb(['shell', 'cat', '/sdcard/window_dump.xml'])

        # Get current activity
        activity_info = self._run_adb(['shell', 'dumpsys', 'activity', 'activities'])
        current_activity = self._extract_current_activity(activity_info)

        return {
            'ui_xml': ui_xml,
            'current_activity': current_activity
        }

    def _extract_current_activity(self, activity_dump: str) -> str:
        """Extract current activity from dumpsys output"""
        for line in activity_dump.split('\n'):
            if 'mFocusedActivity' in line:
                # Extract activity name from line like: mFocusedActivity: ActivityRecord{... com.motiondetector/.MainActivity t...}
                match = re.search(r'com\.\w+/(.+?)\s', line)
                if match:
                    return match.group(1)
        return "Unknown"

    def parse_screen_from_xml(self, ui_xml: str, screen_name: str) -> Screen:
        """Parse UI elements from XML and create Screen object"""
        try:
            root = ET.fromstring(ui_xml)
            elements = []
            element_counter = 0

            # Walk through XML tree and find interactive elements
            for node in self._walk_xml_tree(root):
                if self._is_interactive_element(node):
                    element = self._parse_element(node, element_counter)
                    if element:
                        elements.append(element)
                        element_counter += 1

            return Screen(
                screen_name=screen_name,
                elements=elements,
                activity_name=self._extract_current_activity(
                    self._run_adb(['shell', 'dumpsys', 'activity', 'activities'])
                )
            )

        except Exception as e:
            print(f"Error parsing screen: {e}")
            return Screen(screen_name=screen_name, elements=[])

    def _walk_xml_tree(self, node):
        """Generator to walk through XML tree"""
        yield node
        for child in node:
            yield from self._walk_xml_tree(child)

    def _is_interactive_element(self, node) -> bool:
        """Check if node represents an interactive element more reliably."""
        is_clickable = node.get('clickable', 'false') == 'true'
        class_name = node.get('class', '')

        # List of inherently interactive class types
        interactive_classes = {
            'android.widget.Button',
            'android.widget.ImageButton',
            'android.widget.CheckBox',
            'android.widget.Switch',
            'android.widget.ToggleButton',
            'android.widget.Spinner',
            'android.widget.SeekBar',
            'android.widget.EditText',
            'android.support.design.widget.FloatingActionButton',
            'android.widget.RadioButton'
        }

        # An element is interactive if it is explicitly clickable or belongs to an interactive class type.
        # We also ensure it has bounds, as an element without a location on screen cannot be interacted with.
        has_bounds = node.get('bounds', '[]') != '[]'

        return (is_clickable or class_name in interactive_classes) and has_bounds

    def _parse_element(self, node, element_id: int) -> Optional[UIElement]:
        """Parse individual UI element"""
        text = node.get('text', '')
        resource_id = node.get('resource-id', '')
        content_desc = node.get('content-desc', '')
        bounds = node.get('bounds', '')
        class_name = node.get('class', '')
        clickable = node.get('clickable', 'false') == 'true'
        enabled = node.get('enabled', 'true') == 'true'

        coordinates = self._parse_bounds(bounds)
        element_type = self._determine_element_type(class_name, text, resource_id)

        return UIElement(
            type=element_type,
            class_name=class_name,
            text=text,
            resource_id=resource_id,
            content_desc=content_desc,
            coordinates=coordinates,
            clickable=clickable,
            enabled=enabled,
            bounds=bounds,
            element_id=f"element_{element_id:03d}"
        )

    def _parse_bounds(self, bounds: str) -> Dict:
        """Parse bounds string to extract coordinates"""
        if not bounds or not bounds.startswith('['):
            return {}

        try:
            matches = re.findall(r'\[(\d+),(\d+)\]', bounds)
            if len(matches) >= 2:
                x1, y1 = map(int, matches[0])
                x2, y2 = map(int, matches[1])

                return {
                    'top_left': {'x': x1, 'y': y1},
                    'bottom_right': {'x': x2, 'y': y2},
                    'center': {'x': (x1 + x2) // 2, 'y': (y1 + y2) // 2},
                    'width': x2 - x1,
                    'height': y2 - y1,
                    'area': (x2 - x1) * (y2 - y1)
                }
        except Exception:
            pass

        return {}

    def _determine_element_type(self, class_name: str, text: str, resource_id: str) -> str:
        """Determine element type based on class and properties with higher accuracy."""
        
        # Prioritize full class name for accuracy
        class_map = {
            'android.widget.Button': 'button',
            'android.widget.ImageButton': 'button',
            'android.widget.CheckBox': 'checkbox',
            'android.widget.Switch': 'switch',
            'android.widget.ToggleButton': 'switch',
            'android.widget.Spinner': 'dropdown',
            'android.widget.SeekBar': 'slider',
            'android.widget.EditText': 'text_input',
            'android.widget.TextView': 'text',
            'android.widget.ImageView': 'image',
            'android.support.design.widget.FloatingActionButton': 'button',
        }

        if class_name in class_map:
            return class_map[class_name]

        # Fallback for custom views or less common widgets
        class_lower = class_name.lower()
        if 'button' in class_lower:
            return 'button'
        if 'switch' in class_lower:
            return 'switch'
        if 'edittext' in class_lower:
            return 'text_input'
        if 'textview' in class_lower:
            return 'text'
        if 'imageview' in class_lower:
            return 'image'
        if 'view' in class_lower: # Generic fallback
            return 'view'
            
        return 'unknown'

    def analyze_current_screen(self, screen_name: str = "current_screen") -> Screen:
        """Analyze the current visible screen"""
        print(f"Analyzing screen: {screen_name}")

        screen_info = self.get_current_screen_info()
        if not screen_info['ui_xml']:
            print("Failed to get UI dump")
            return Screen(screen_name=screen_name, elements=[])

        screen = self.parse_screen_from_xml(screen_info['ui_xml'], screen_name)
        screen.activity_name = screen_info['current_activity']

        return screen

    def launch_app(self) -> bool:
        """Launch the target app"""
        print(f"Launching {self.package_name}...")
        launch_command = ['shell', 'monkey', '-p', self.package_name, '-c', 'android.intent.category.LAUNCHER', '1']
        result = self._run_adb(launch_command)

        if 'No activities found' in result:
            print(f"Failed to launch {self.package_name}")
            return False

        time.sleep(3)  # Wait for app to load
        return True

    def click_element(self, coordinates: Dict) -> bool:
        """Click on element by coordinates"""
        if not coordinates or 'center' not in coordinates:
            return False

        x, y = coordinates['center']['x'], coordinates['center']['y']
        click_command = ['shell', 'input', 'tap', str(x), str(y)]

        print(f"Clicking at coordinates: ({x}, {y})")
        result = self._run_adb(click_command)
        time.sleep(2)  # Wait for navigation

        return True

    def generate_app_flow_map(self) -> Dict:
        """Generate comprehensive app flow map"""
        print("Map Generating App Flow Map")
        print("=" * 50)

        if not self.device:
            return {'error': 'No connected Android device found'}

        # Launch app
        if not self.launch_app():
            return {'error': f'Failed to launch {self.package_name}'}

        # Analyze main screen
        main_screen = self.analyze_current_screen("MainActivity")
        self.screens.append(main_screen)

        # Generate app flow data
        app_flow_data = {
            'package': self.package_name,
            'timestamp': int(time.time()),
            'device': self.device,
            'screens': [],
            'summary': {}
        }

        # Convert screens to dictionaries
        for screen in self.screens:
            screen_dict = asdict(screen)
            screen_dict['elements'] = [asdict(elem) for elem in screen.elements]
            app_flow_data['screens'].append(screen_dict)

        # Generate summary
        total_elements = sum(len(screen.elements) for screen in self.screens)
        button_count = sum(1 for screen in self.screens
                          for elem in screen.elements if elem.type == 'button')
        slider_count = sum(1 for screen in self.screens
                          for elem in screen.elements if elem.type == 'slider')

        app_flow_data['summary'] = {
            'total_screens': len(self.screens),
            'total_elements': total_elements,
            'buttons': button_count,
            'sliders': slider_count,
            'interactive_elements': button_count + slider_count
        }

        return app_flow_data

    def save_app_flow_map(self, app_data: Dict, filename: str = "app_flow_map.json"):
        """Save app flow map to JSON file"""
        try:
            with open(filename, 'w', encoding='utf-8') as f:
                json.dump(app_data, f, indent=2, ensure_ascii=False)
            print(f"OK App flow map saved to {filename}")
        except Exception as e:
            print(f"X Error saving app flow map: {e}")

    def print_coordinates_summary(self, app_data: Dict):
        """Print a summary of coordinates for quick reference"""
        print("\n> Button Coordinates Summary:")
        print("-" * 40)

        for screen in app_data.get('screens', []):
            print(f"\nMobile Screen: {screen.get('screen_name', 'Unknown')}")

            buttons = [elem for elem in screen.get('elements', []) if elem.get('type') == 'button']
            if buttons:
                for i, button in enumerate(buttons, 1):
                    coords = button.get('coordinates', {})
                    center = coords.get('center', {})
                    text = button.get('text', 'No Text') or button.get('resource_id', 'No ID')

                    print(f"  {i:2d}. {text[:30]:30s}")
                    print(f"      Center: ({center.get('x', 0):4d}, {center.get('y', 0):4d})")
                    print(f"      Size: {coords.get('width', 0):4d}x{coords.get('height', 0):4d}")

            # Show sliders
            sliders = [elem for elem in screen.get('elements', []) if elem.get('type') == 'slider']
            if sliders:
                print(f"\nControls Sliders ({len(sliders)}):")
                for slider in sliders:
                    coords = slider.get('coordinates', {})
                    center = coords.get('center', {})
                    text = slider.get('resource_id', 'No ID') or slider.get('text', 'No Text')
                    print(f"      • {text}: Center ({center.get('x', 0)}, {center.get('y', 0)})")

def main():
    """Main function to run app flow analysis"""
    analyzer = AppFlowAnalyzer("com.motiondetector")

    if not analyzer.device:
        print("X No connected Android device found.")
        print("Please connect your device and enable USB debugging.")
        return

    print(f"Mobile Connected to device: {analyzer.device}")

    # Generate app flow map
    app_flow_data = analyzer.generate_app_flow_map()

    if 'error' in app_flow_data:
        print(f"X Error: {app_flow_data['error']}")
        return

    # Save results
    analyzer.save_app_flow_map(app_flow_data)

    # Print coordinates summary
    analyzer.print_coordinates_summary(app_flow_data)

    # Print summary
    summary = app_flow_data.get('summary', {})
    print(f"\nChart Analysis Summary:")
    print(f"   Screens analyzed: {summary.get('total_screens', 0)}")
    print(f"   Total elements: {summary.get('total_elements', 0)}")
    print(f"   Buttons: {summary.get('buttons', 0)}")
    print(f"   Sliders: {summary.get('sliders', 0)}")

if __name__ == "__main__":
    main()