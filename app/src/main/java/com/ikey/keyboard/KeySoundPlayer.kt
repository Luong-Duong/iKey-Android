package com.ikey.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool

/**
 * Trình phát âm thanh gõ phím độ trễ thấp bằng SoundPool.
 *
 * HƯỚNG DẪN THAY ÂM THANH CHUẨN iOS:
 * Chép 3 file âm thanh định dạng .ogg vào thư mục `app/src/main/res/raw/`:
 *   1. `app/src/main/res/raw/key_tap.ogg`    (âm thanh phím chữ/số thông thường)
 *   2. `app/src/main/res/raw/key_delete.ogg` (âm thanh phím xóa Backspace)
 *   3. `app/src/main/res/raw/key_space.ogg`  (âm thanh phím Space / Enter / chức năng)
 *
 * Khi có sẵn các file trên trong `res/raw/`, SoundPool sẽ tự động nạp và phát trực tiếp.
 * Nếu chưa có, hệ thống sẽ tự động fallback sang âm thanh chuẩn của Android AudioManager.
 */
class KeySoundPlayer(context: Context) {

    enum class SoundType {
        STANDARD,
        DELETE,
        SPACE
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val soundPool: SoundPool

    private var tapSoundId: Int = 0
    private var deleteSoundId: Int = 0
    private var spaceSoundId: Int = 0

    init {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(audioAttributes)
            .build()

        loadOptionalRawSounds(context)
    }

    @SuppressLint("DiscouragedApi")
    private fun loadOptionalRawSounds(context: Context) {
        val res = context.resources
        val pkg = context.packageName

        val tapResId = res.getIdentifier("key_tap", "raw", pkg)
        if (tapResId != 0) {
            tapSoundId = soundPool.load(context, tapResId, 1)
        }

        val deleteResId = res.getIdentifier("key_delete", "raw", pkg)
        if (deleteResId != 0) {
            deleteSoundId = soundPool.load(context, deleteResId, 1)
        }

        val spaceResId = res.getIdentifier("key_space", "raw", pkg)
        if (spaceResId != 0) {
            spaceSoundId = soundPool.load(context, spaceResId, 1)
        }
    }

    fun play(type: SoundType) {
        when (type) {
            SoundType.STANDARD -> {
                if (tapSoundId != 0) {
                    soundPool.play(tapSoundId, 1f, 1f, 1, 0, 1f)
                } else {
                    audioManager.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, -1f)
                }
            }
            SoundType.DELETE -> {
                if (deleteSoundId != 0) {
                    soundPool.play(deleteSoundId, 1f, 1f, 1, 0, 1f)
                } else {
                    audioManager.playSoundEffect(AudioManager.FX_KEYPRESS_DELETE, -1f)
                }
            }
            SoundType.SPACE -> {
                if (spaceSoundId != 0) {
                    soundPool.play(spaceSoundId, 1f, 1f, 1, 0, 1f)
                } else {
                    audioManager.playSoundEffect(AudioManager.FX_KEYPRESS_SPACEBAR, -1f)
                }
            }
        }
    }

    fun release() {
        soundPool.release()
    }
}
