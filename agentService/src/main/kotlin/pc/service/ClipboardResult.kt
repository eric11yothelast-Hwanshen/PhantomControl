package pc.service

import android.os.Parcel
import android.os.Parcelable

/**
 * 剪貼簿操作結果（透過 AIDL 在 UserService 與 App 進程間傳遞）。
 */
data class ClipboardResult(
    val ok: Boolean,
    val text: String = "",
    val error: String = "",
) : Parcelable {

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(if (ok) 1 else 0)
        dest.writeString(text)
        dest.writeString(error)
    }

    companion object CREATOR : Parcelable.Creator<ClipboardResult> {
        override fun createFromParcel(source: Parcel): ClipboardResult = ClipboardResult(
            ok = source.readInt() != 0,
            text = source.readString().orEmpty(),
            error = source.readString().orEmpty(),
        )

        override fun newArray(size: Int): Array<ClipboardResult?> = arrayOfNulls(size)
    }
}
