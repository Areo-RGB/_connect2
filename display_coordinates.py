#!/usr/bin/env python3
"""
Display Button Coordinates from App Flow Map
Shows formatted coordinates for easy reference and testing
"""

import json

def display_button_coordinates():
    """Display button coordinates from the sample app flow map"""

    print("=" * 60)
    print("MOTION DETECTOR APP - BUTTON COORDINATES")
    print("=" * 60)

    try:
        with open('sample_app_flow_map.json', 'r', encoding='utf-8') as f:
            app_data = json.load(f)
    except FileNotFoundError:
        print("Error: sample_app_flow_map.json not found")
        return

    for screen in app_data.get('screens', []):
        print(f"\nSCREEN: {screen.get('screen_name', 'Unknown')}")
        print("-" * 40)

        # Show buttons first
        buttons = [elem for elem in screen.get('elements', []) if elem.get('type') == 'button']
        if buttons:
            print("\nBUTTONS:")
            for i, button in enumerate(buttons, 1):
                coords = button.get('coordinates', {})
                center = coords.get('center', {})
                bounds = button.get('bounds', '')

                print(f"  {i}. {button.get('text', 'No Text')}")
                print(f"     Resource ID: {button.get('resource_id', 'None')}")
                print(f"     Center: ({center.get('x', 0):4d}, {center.get('y', 0):4d})")
                print(f"     Bounds: {bounds}")
                print(f"     Size: {coords.get('width', 0):4d} x {coords.get('height', 0):4d}")
                print(f"     ADB Command: adb shell input tap {center.get('x', 0)} {center.get('y', 0)}")
                print()

        # Show sliders
        sliders = [elem for elem in screen.get('elements', []) if elem.get('type') == 'slider']
        if sliders:
            print("SLIDERS:")
            for i, slider in enumerate(sliders, 1):
                coords = slider.get('coordinates', {})
                center = coords.get('center', {})
                resource_id = slider.get('resource_id', 'No ID')

                print(f"  {i}. {resource_id}")
                print(f"     Center: ({center.get('x', 0):4d}, {center.get('y', 0):4d})")
                print(f"     Size: {coords.get('width', 0):4d} x {coords.get('height', 0):4d}")
                print()

        # Show dropdowns
        dropdowns = [elem for elem in screen.get('elements', []) if elem.get('type') == 'dropdown']
        if dropdowns:
            print("DROPDOWNS:")
            for i, dropdown in enumerate(dropdowns, 1):
                coords = dropdown.get('coordinates', {})
                center = coords.get('center', {})
                resource_id = dropdown.get('resource_id', 'No ID')

                print(f"  {i}. {resource_id}")
                print(f"     Center: ({center.get('x', 0):4d}, {center.get('y', 0):4d})")
                print(f"     Size: {coords.get('width', 0):4d} x {coords.get('height', 0):4d}")
                print()

    # Summary
    summary = app_data.get('summary', {})
    print("=" * 60)
    print("SUMMARY:")
    print(f"  Total Screens: {summary.get('total_screens', 0)}")
    print(f"  Total Elements: {summary.get('total_elements', 0)}")
    print(f"  Buttons: {summary.get('buttons', 0)}")
    print(f"  Sliders: {summary.get('sliders', 0)}")
    print(f"  Interactive Elements: {summary.get('interactive_elements', 0)}")
    print("=" * 60)

def generate_click_commands():
    """Generate ADB click commands for quick testing"""

    print("\nADB CLICK COMMANDS FOR TESTING:")
    print("=" * 50)

    try:
        with open('sample_app_flow_map.json', 'r', encoding='utf-8') as f:
            app_data = json.load(f)
    except FileNotFoundError:
        print("Error: sample_app_flow_map.json not found")
        return

    for screen in app_data.get('screens', []):
        elements = screen.get('elements', [])

        # Generate commands for all interactive elements
        print(f"\n# {screen.get('screen_name', 'Unknown')} Commands")
        print()

        for i, element in enumerate(elements):
            if element.get('clickable', False):
                coords = element.get('coordinates', {})
                center = coords.get('center', {})
                x, y = center.get('x', 0), center.get('y', 0)

                element_name = element.get('text', element.get('resource_id', f'element_{i}'))
                element_type = element.get('type', 'unknown')

                print(f"# {element_type.title()}: {element_name}")
                print(f"adb shell input tap {x} {y}")
                print()

if __name__ == "__main__":
    display_button_coordinates()
    generate_click_commands()