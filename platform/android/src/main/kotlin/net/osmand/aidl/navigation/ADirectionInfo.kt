package net.osmand.aidl.navigation

import android.os.Parcel
import android.os.Parcelable

/**
 * OsmAnd's navigation update, with the parcel layout of OsmAnd's `ADirectionInfo.java` (GPL-3.0,
 * OsmAnd/src/net/osmand/aidl/navigation/ADirectionInfo.java): distance to the next turn (m), `TurnType` value,
 * left-hand traffic. OsmAnd sends -1/-1 when it is not navigating (`OsmandAidlApi.registerForNavigationUpdates`).
 */
class ADirectionInfo(val distanceTo: Int, val turnType: Int, val isLeftSide: Boolean) : Parcelable {
    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(distanceTo)
        dest.writeInt(turnType)
        dest.writeByte(if (isLeftSide) 1 else 0)
    }

    override fun describeContents(): Int = 0

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<ADirectionInfo> = object : Parcelable.Creator<ADirectionInfo> {
            override fun createFromParcel(p: Parcel) = ADirectionInfo(p.readInt(), p.readInt(), p.readByte().toInt() != 0)
            override fun newArray(size: Int): Array<ADirectionInfo?> = arrayOfNulls(size)
        }
    }
}
