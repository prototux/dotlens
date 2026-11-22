package net.osmand.aidl.navigation

import android.os.Parcel
import android.os.Parcelable

/** Empty, as OsmAnd's `StopNavigationParams.java` (GPL-3.0). */
class StopNavigationParams : Parcelable {
    override fun writeToParcel(dest: Parcel, flags: Int) = Unit

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<StopNavigationParams> = object : Parcelable.Creator<StopNavigationParams> {
            override fun createFromParcel(p: Parcel) = StopNavigationParams()
            override fun newArray(size: Int): Array<StopNavigationParams?> = arrayOfNulls(size)
        }
    }
}
