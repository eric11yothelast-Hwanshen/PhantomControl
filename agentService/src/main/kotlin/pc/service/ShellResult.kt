package pc.service

import android.os.Parcel
import android.os.Parcelable

/**
 * Shell 命令執行結果，透過 AIDL 在 UserService 與 App 進程間傳遞。
 */
data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
) : Parcelable {

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(exitCode)
        dest.writeString(stdout)
        dest.writeString(stderr)
        dest.writeInt(if (timedOut) 1 else 0)
    }

    companion object CREATOR : Parcelable.Creator<ShellResult> {
        override fun createFromParcel(source: Parcel): ShellResult = ShellResult(
            exitCode = source.readInt(),
            stdout = source.readString().orEmpty(),
            stderr = source.readString().orEmpty(),
            timedOut = source.readInt() != 0,
        )

        override fun newArray(size: Int): Array<ShellResult?> = arrayOfNulls(size)
    }
}
