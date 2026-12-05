/*
  VileSub: certificate validation with trust-on-first-use pinning.

  Replaces DSub's trust-all TrustManager and hostname verifier (CVE-2018-1000664).
  A certificate is accepted only if:
    1. Android's system trust store accepts it and the hostname matches, or
    2. its SHA-256 fingerprint matches a pin the user approved for that exact host:port.
  Anything else fails the TLS handshake with UntrustedCertificateException, which
  the UI turns into an approve/reject dialog showing the fingerprint.
*/
package github.daneren2005.dsub.util;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.DialogInterface;
import android.util.Log;

import androidx.appcompat.app.AlertDialog;

import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.text.DateFormat;
import java.util.Locale;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLEngine;
import java.net.Socket;

import github.daneren2005.dsub.R;

public final class CertificatePins {
	private static final String TAG = CertificatePins.class.getSimpleName();
	private static final String PREFS = "vilesub_cert_pins";

	private static SSLSocketFactory socketFactory;
	private static HostnameVerifier hostnameVerifier;

	private CertificatePins() {}

	/** Thrown (wrapped inside the SSL exception) when a server presents a certificate the user has not approved. */
	public static class UntrustedCertificateException extends CertificateException {
		public final String hostPort;
		public final String fingerprint;
		public final X509Certificate certificate;
		public final boolean pinChanged;

		UntrustedCertificateException(String hostPort, X509Certificate cert, String fingerprint, boolean pinChanged) {
			super("Untrusted certificate for " + hostPort + " (SHA-256 " + fingerprint + ")");
			this.hostPort = hostPort;
			this.certificate = cert;
			this.fingerprint = fingerprint;
			this.pinChanged = pinChanged;
		}
	}

	public static synchronized void init(Context context) {
		if (socketFactory != null) {
			return;
		}
		final Context app = context.getApplicationContext();
		try {
			TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
			tmf.init((KeyStore) null);
			X509TrustManager system = null;
			for (TrustManager tm : tmf.getTrustManagers()) {
				if (tm instanceof X509TrustManager) {
					system = (X509TrustManager) tm;
					break;
				}
			}
			if (system == null) {
				throw new IllegalStateException("No system X509TrustManager");
			}
			SSLContext ssl = SSLContext.getInstance("TLS");
			ssl.init(null, new TrustManager[]{ new PinningTrustManager(app, system) }, null);
			socketFactory = ssl.getSocketFactory();
		} catch (Exception e) {
			// Fail closed: fall back to the platform default, which validates against the system store.
			Log.e(TAG, "Failed to set up pinning trust manager, using system default", e);
			socketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
		}

		final HostnameVerifier defaultVerifier = HttpsURLConnection.getDefaultHostnameVerifier();
		hostnameVerifier = new HostnameVerifier() {
			@Override
			public boolean verify(String hostname, SSLSession session) {
				if (defaultVerifier.verify(hostname, session)) {
					return true;
				}
				// A user-pinned certificate is trusted for the exact host it was pinned for,
				// even if its CN/SAN does not match (common with self-signed home servers).
				try {
					X509Certificate leaf = (X509Certificate) session.getPeerCertificates()[0];
					String pin = getPin(app, hostPort(hostname, session.getPeerPort()));
					return pin != null && pin.equals(fingerprint(leaf));
				} catch (SSLPeerUnverifiedException e) {
					return false;
				} catch (Exception e) {
					return false;
				}
			}
		};
	}

	public static SSLSocketFactory getSocketFactory(Context context) {
		init(context);
		return socketFactory;
	}

	public static HostnameVerifier getHostnameVerifier(Context context) {
		init(context);
		return hostnameVerifier;
	}

	static String hostPort(String host, int port) {
		return host.toLowerCase(Locale.US) + ":" + (port <= 0 ? 443 : port);
	}

	static String getPin(Context context, String hostPort) {
		return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(hostPort, null);
	}

	public static void savePin(Context context, String hostPort, String fingerprint) {
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(hostPort, fingerprint).apply();
	}

	public static void clearPins(Context context) {
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
	}

	static String fingerprint(X509Certificate cert) throws Exception {
		byte[] digest = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < digest.length; i++) {
			if (i > 0) sb.append(':');
			sb.append(String.format(Locale.US, "%02X", digest[i]));
		}
		return sb.toString();
	}

	private static final class PinningTrustManager extends X509ExtendedTrustManager {
		private final Context context;
		private final X509TrustManager system;

		PinningTrustManager(Context context, X509TrustManager system) {
			this.context = context;
			this.system = system;
		}

		private void check(X509Certificate[] chain, String authType, String host, int port) throws CertificateException {
			if (chain == null || chain.length == 0) {
				throw new CertificateException("Empty certificate chain");
			}
			try {
				system.checkServerTrusted(chain, authType);
				return;
			} catch (CertificateException systemFailure) {
				if (host == null) {
					throw systemFailure;
				}
				String hp = hostPort(host, port);
				String fp;
				try {
					fp = fingerprint(chain[0]);
				} catch (Exception e) {
					throw new CertificateException(e);
				}
				String pin = getPin(context, hp);
				if (pin != null && pin.equals(fp)) {
					return;
				}
				throw new UntrustedCertificateException(hp, chain[0], fp, pin != null);
			}
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
			String host = null;
			int port = -1;
			if (socket instanceof SSLSocket) {
				SSLSession hs = ((SSLSocket) socket).getHandshakeSession();
				if (hs != null) {
					host = hs.getPeerHost();
					port = hs.getPeerPort();
				}
			}
			check(chain, authType, host, port);
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
			check(chain, authType, engine == null ? null : engine.getPeerHost(), engine == null ? -1 : engine.getPeerPort());
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			check(chain, authType, null, -1);
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) throws CertificateException {
			system.checkClientTrusted(chain, authType);
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) throws CertificateException {
			system.checkClientTrusted(chain, authType);
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			system.checkClientTrusted(chain, authType);
		}

		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return system.getAcceptedIssuers();
		}
	}

	public static UntrustedCertificateException findUntrusted(Throwable error) {
		for (int i = 0; error != null && i < 10; i++) {
			if (error instanceof UntrustedCertificateException) {
				return (UntrustedCertificateException) error;
			}
			error = error.getCause();
		}
		return null;
	}

	/**
	 * If the error came from an unapproved certificate, shows the approval dialog and returns true.
	 * onTrusted runs after the user approves, so the caller can retry.
	 */
	public static boolean handleError(final Activity activity, Throwable error, final Runnable onTrusted) {
		final UntrustedCertificateException e = findUntrusted(error);
		if (e == null || activity == null || activity.isFinishing()) {
			return false;
		}
		X509Certificate c = e.certificate;
		DateFormat df = DateFormat.getDateInstance(DateFormat.MEDIUM);
		String details = activity.getString(e.pinChanged ? R.string.cert_changed_message : R.string.cert_untrusted_message, e.hostPort)
				+ "\n\n" + activity.getString(R.string.cert_subject) + " " + c.getSubjectX500Principal().getName()
				+ "\n" + activity.getString(R.string.cert_issuer) + " " + c.getIssuerX500Principal().getName()
				+ "\n" + activity.getString(R.string.cert_valid) + " " + df.format(c.getNotBefore()) + " - " + df.format(c.getNotAfter())
				+ "\n\nSHA-256:\n" + e.fingerprint;

		new AlertDialog.Builder(activity)
				.setIcon(android.R.drawable.ic_dialog_alert)
				.setTitle(e.pinChanged ? R.string.cert_changed_title : R.string.cert_untrusted_title)
				.setMessage(details)
				.setPositiveButton(R.string.cert_trust, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						savePin(activity, e.hostPort, e.fingerprint);
						if (onTrusted != null) {
							onTrusted.run();
						}
					}
				})
				.setNegativeButton(R.string.cert_reject, null)
				.setCancelable(true)
				.show();
		return true;
	}
}
