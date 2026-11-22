package net.osmand.aidl.navigation

import android.os.Parcel
import android.os.Parcelable

/**
 * A route to start, parcel layout of OsmAnd's `NavigateParams.java` (GPL-3.0). A start of 0,0 means "from the
 * current position" (`OsmandAidlApi`, AIDL_NAVIGATE receiver); [profile] is an OsmAnd mode key (`pedestrian`,
 * `bicycle`, `car`); [force] replaces a running navigation.
 */
class NavigateParams(
    val startName: String?,
    val startLat: Double,
    val startLon: Double,
    val destName: String?,
    val destLat: Double,
    val destLon: Double,
    val profile: String?,
    val force: Boolean,
    val needLocationPermission: Boolean,
) : Parcelable {
    override fun writeToParcel(out: Parcel, flags: Int) {
        out.writeString(startName)
        out.writeDouble(startLat)
        out.writeDouble(startLon)
        out.writeString(destName)
        out.writeDouble(destLat)
        out.writeDouble(destLon)
        out.writeString(profile)
        out.writeByte(if (force) 1 else 0)
        out.writeByte(if (needLocationPermission) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<NavigateParams> = object : Parcelable.Creator<NavigateParams> {
            override fun createFromParcel(p: Parcel) = NavigateParams(
                p.readString(), p.readDouble(), p.readDouble(), p.readString(), p.readDouble(), p.readDouble(),
                p.readString(), p.readByte().toInt() != 0, p.readByte().toInt() != 0,
            )
            override fun newArray(size: Int): Array<NavigateParams?> = arrayOfNulls(size)
        }
    }
}
