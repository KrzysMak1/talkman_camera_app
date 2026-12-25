#!/usr/bin/env python3
"""Check the active About section's identity and resource bindings offline."""
import pathlib
import re
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(sys.argv.pop(1)) if len(sys.argv) > 1 else pathlib.Path(__file__).resolve().parents[2]
ACTIVITY = ROOT / 'app/src/main/java/net/sourceforge/opencamera/lumiaui/WinSettingsActivity.java'
RES = ROOT / 'app/src/main/res'


def strings(path):
    return {element.attrib['name']: element.text for element in ET.parse(path).findall('string')}


class AboutBranding(unittest.TestCase):
    def test_active_about_uses_project_not_reference_identity(self):
        source = ACTIVITY.read_text()
        about = source[source.index('panel.heading(getText(R.string.win_NLCommonAboutAppNameText))'):source.index('    private String value(String id)')]
        for obsolete in ('WINDOWS_VERSION', 'win_NLNokiaCameraCopyrightNokiaCopyrightText', 'win_NLCommonMSFTAboutTermsText', 'win_NLCommonMSFTAboutPrivacyText', 'microsoft.com'):
            self.assertNotIn(obsolete, about)
        self.assertIn('installedVersion()', about)
        self.assertIn('R.string.lumia_about_project_attribution', about)
        self.assertIn('R.string.lumia_about_licence', about)
        self.assertIn('showProjectLicence()', about)
        self.assertIn('R.string.lumia_about_project_source', about)
        self.assertIn('https://github.com/KrzysMak1/talkman_camera_app', about)
        self.assertIn('getPackageManager().getPackageInfo(getPackageName(), 0).versionName', source)
        self.assertIn('getAssets().open("gpl-3.0.txt")', source)
        self.assertIn('Settings.ACTION_APPLICATION_DETAILS_SETTINGS', source)

    def test_both_localizations_describe_actual_project(self):
        for locale in ('values', 'values-pl'):
            with self.subTest(locale=locale):
                project = strings(RES / locale / 'lumia_ui_strings.xml')
                references = strings(RES / locale / 'lumia_windows_strings.xml')
                for key in ('lumia_about_project_attribution', 'lumia_about_licence', 'lumia_about_project_source', 'lumia_about_version_unavailable', 'lumia_about_licence_unavailable'):
                    self.assertTrue(project.get(key))
                for literal in ('KrzysMak1', 'Open Camera', 'Mark Harman', 'GPL'):
                    self.assertIn(literal, project['lumia_about_project_attribution'])
                self.assertNotIn('Microsoft', project['lumia_about_project_attribution'])
                self.assertIn('Microsoft Corporation', references['win_NLCommonMSFTAboutCopyrightText'])
                self.assertIn('Microsoft Mobile', references['win_NLNokiaCameraCopyrightNokiaCopyrightText'])


if __name__ == '__main__':
    unittest.main()
