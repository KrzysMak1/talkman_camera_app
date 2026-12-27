# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib,unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
class SourceTest(unittest.TestCase):
    def test_explicit_tap_only(self):
        p=(ROOT/'app/src/main/java/net/sourceforge/opencamera/preview/Preview.java').read_text()
        self.assertIn('tryAutoFocus(false, !clear_focus_areas, tapReleaseOwner)',p)
        self.assertIn('tryAutoFocus(startup, manual, null)',p)
        self.assertIn('autoFocusCompleted(manual, success, false, tapReleaseToken)',p)
        self.assertIn('reset_continuous_focus_runnable == this',p)
        self.assertIn('tapReleaseGate.consume(tapReleaseToken, camera_controller)',p)
        for f in ('clearFocusAreas()', 'cancelAutoFocus()', 'removePendingContinuousFocusReset()', 'switchVideo(boolean during_startup, boolean change_user_pref)', 'takePicturePressed(boolean photo_snapshot, boolean continuous_fast_burst)', 'pausePreview(boolean stop_preview)'):
            self.assertIn('invalidateTapRelease();',p.split('void '+f+' {',1)[1][:150])
    def test_hardware_before_suppression(self):
        main=(ROOT/'app/src/main/java/net/sourceforge/opencamera/MainActivity.java').read_text()
        p=(ROOT/'app/src/main/java/net/sourceforge/opencamera/preview/Preview.java').read_text()
        d=main.split('public boolean dispatchKeyEvent(KeyEvent event) {',1)[1]
        self.assertLess(d.index('preview.observeTapReleaseKey('),d.index('return super.dispatchKeyEvent(event);'))
        for method in ('onKeyDown','onKeyUp'):
            block=main.split('public boolean '+method+'(int keyCode, KeyEvent event) {',1)[1]
            self.assertLess(block.index('preview.observeTapReleaseKey('),block.index('if( camera_in_background )'))
        for key in ('KEYCODE_FOCUS','KEYCODE_CAMERA','KEYCODE_VOLUME_UP','KEYCODE_VOLUME_DOWN','KEYCODE_MEDIA_PREVIOUS','KEYCODE_MEDIA_PLAY_PAUSE','KEYCODE_MEDIA_STOP','KEYCODE_SPACE','KEYCODE_NUMPAD_5'):
            self.assertIn('case KeyEvent.'+key,p)
        self.assertIn('tapReleaseGate.observeKey(mask, down)',p)
    def test_scope_and_existing_action(self):
        p=(ROOT/'app/src/main/java/net/sourceforge/opencamera/preview/Preview.java').read_text()
        s=p.split('private boolean tapReleaseScope(',1)[1].split('private void tryAutoFocus',1)[0]
        for x in ('!is_video','!isTakingPhotoOrOnTimer()','!using_face_detection','RAWPref'.replace('RAWPref','RAWPREF_JPEG_ONLY'),'!is_exposure_locked','!is_white_balance_locked','!LumiaWindowsArc.enabled(getContext())','!((MainActivity)getContext()).isWindowsCameraUi()','focus_mode_continuous_picture','PhotoMode.Standard','getCameraIdSPhysicalPref() == null'):
            self.assertIn(x,s)
        self.assertIn('clearFocusAreas();\n                        continuousFocusReset();',p)
        self.assertIn('reset_continuous_focus_handler.postDelayed(reset_continuous_focus_runnable, 3000);',p)
if __name__=='__main__':unittest.main()
