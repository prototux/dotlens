package net.osmand.aidl.navigation

import android.os.Parcel
import android.os.Parcelable

/**
 * Subscribe ([subscribeToUpdates] true) or, with the [callbackId] OsmAnd returned, unsubscribe. Parcel layout of
 * OsmAnd's `ANavigationUpdateParams.java` (GPL-3.0): the id, then the flag as a byte.
 */
class ANavigationUpdateParams(val subscribeToUpdates: Boolean = true, val callbackId: Long = -1L) : Parcelable {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeLong(callbackId)
        dest.writeByte(if (subscribeToUpdates) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<ANavigationUpdateParams> = object : Parcelable.Creator<ANavigationUpdateParams> {
            override fun createFromParcel(p: Parcel): ANavigationUpdateParams {
                val id = p.readLong()
                return ANavigationUpdateParams(p.readByte().toInt() != 0, id)
            }
            override fun newArray(size: Int): Array<ANavigationUpdateParams?> = arrayOfNulls(size)
        }
    }
}
