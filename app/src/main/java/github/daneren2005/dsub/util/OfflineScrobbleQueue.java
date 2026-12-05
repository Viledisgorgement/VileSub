package github.daneren2005.dsub.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persistent queue of scrobbles that could not be sent to the server at play time,
 * either because the app is in offline mode or because the device had no network.
 * Each entry keeps the real time of the play so it is submitted with its original
 * timestamp (Subsonic scrobble "time" parameter) once the server is reachable again.
 */
public final class OfflineScrobbleQueue {
	public static final Object LOCK = new Object();

	private OfflineScrobbleQueue() {}

	/** Queue a play by server song id. */
	public static void enqueueId(Context context, String id, long time) {
		enqueue(context, id, null, time);
	}

	/** Queue a play that must be looked up on the server by search criteria. */
	public static void enqueueSearch(Context context, String search, long time) {
		enqueue(context, null, search, time);
	}

	private static void enqueue(Context context, String id, String search, long time) {
		synchronized (LOCK) {
			SharedPreferences offline = Util.getOfflineSync(context);
			int index = offline.getInt(Constants.OFFLINE_SCROBBLE_COUNT, 0) + 1;
			SharedPreferences.Editor editor = offline.edit();
			if (id != null) {
				editor.putString(Constants.OFFLINE_SCROBBLE_ID + index, id);
				editor.remove(Constants.OFFLINE_SCROBBLE_SEARCH + index);
			} else {
				editor.putString(Constants.OFFLINE_SCROBBLE_SEARCH + index, search);
				editor.remove(Constants.OFFLINE_SCROBBLE_ID + index);
			}
			editor.putLong(Constants.OFFLINE_SCROBBLE_TIME + index, time);
			editor.putInt(Constants.OFFLINE_SCROBBLE_COUNT, index);
			editor.commit();
		}
	}
}
