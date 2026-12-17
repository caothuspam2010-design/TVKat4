package com.tvkat4.tv.player;

import android.os.Build;
import android.util.Log;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class TLSSocketFactory extends SSLSocketFactory {

    private static final String TAG = "TVKat4_TLS";
    private static final SSLSocketFactory DEFAULT_SYSTEM_SOCKET_FACTORY = HttpsURLConnection.getDefaultSSLSocketFactory();
    private static final HostnameVerifier DEFAULT_HOSTNAME_VERIFIER = HttpsURLConnection.getDefaultHostnameVerifier();
    private static volatile boolean lastPermissiveSetting = false;
    private static volatile boolean configuredOnce = false;
    private final SSLSocketFactory internalSSLSocketFactory;

    public static final X509TrustManager TRUST_ALL_MANAGER = new X509TrustManager() {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {}

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {}

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    };

    private static SSLContext createTlsContext() throws NoSuchAlgorithmException {
        try {
            return SSLContext.getInstance("TLSv1.2");
        } catch (NoSuchAlgorithmException e) {
            return SSLContext.getInstance("TLS");
        }
    }

    public TLSSocketFactory() throws KeyManagementException, NoSuchAlgorithmException {
        SSLContext context = createTlsContext();
        context.init(null, new TrustManager[]{TRUST_ALL_MANAGER}, new SecureRandom());
        internalSSLSocketFactory = context.getSocketFactory();
    }

    public TLSSocketFactory(TrustManager[] trustManagers) throws KeyManagementException, NoSuchAlgorithmException {
        SSLContext context = createTlsContext();
        context.init(null, trustManagers, new SecureRandom());
        internalSSLSocketFactory = context.getSocketFactory();
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return internalSSLSocketFactory.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return internalSSLSocketFactory.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(), null);
    }

    @Override
    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(s, host, port, autoClose), host);
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException, UnknownHostException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(host, port), host);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException, UnknownHostException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(host, port, localHost, localPort), host);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        String hostName = host != null ? host.getHostName() : null;
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(host, port), hostName);
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        String hostName = address != null ? address.getHostName() : null;
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(address, port, localAddress, localPort), hostName);
    }

    private Socket enableTLSOnSocket(Socket socket, String host) {
        if (socket instanceof SSLSocket) {
            SSLSocket sslSocket = (SSLSocket) socket;
            if (host != null && !host.trim().isEmpty()) {
                String cleanHost = host.trim();
                try {
                    java.lang.reflect.Method setHostname = sslSocket.getClass().getMethod("setHostname", String.class);
                    setHostname.invoke(sslSocket, cleanHost);
                } catch (Throwable ignored) {}
                try {
                    java.lang.reflect.Method setUseSessionTickets = sslSocket.getClass().getMethod("setUseSessionTickets", boolean.class);
                    setUseSessionTickets.invoke(sslSocket, true);
                } catch (Throwable ignored) {}
            }
            try {
                String[] supportedProtocols = sslSocket.getSupportedProtocols();
                List<String> enabledProtocols = new ArrayList<>();
                for (String protocol : supportedProtocols) {
                    if ("TLSv1.3".equals(protocol) || "TLSv1.2".equals(protocol)
                            || "TLSv1.1".equals(protocol) || "TLSv1".equals(protocol)) {
                        enabledProtocols.add(protocol);
                    }
                }
                if (!enabledProtocols.isEmpty()) {
                    sslSocket.setEnabledProtocols(enabledProtocols.toArray(new String[0]));
                }
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.LOLLIPOP) {
                    String[] currentCiphers = sslSocket.getEnabledCipherSuites();
                    String[] supportedCiphers = sslSocket.getSupportedCipherSuites();
                    if (supportedCiphers != null && supportedCiphers.length > 0) {
                        List<String> mergedCiphers = new ArrayList<>();
                        if (currentCiphers != null) {
                            for (String c : currentCiphers) {
                                if (!mergedCiphers.contains(c)) {
                                    mergedCiphers.add(c);
                                }
                            }
                        }
                        for (String c : supportedCiphers) {
                            if (c != null && !mergedCiphers.contains(c)
                                    && (c.contains("_AES_") || c.contains("_CHACHA20_"))
                                    && !c.contains("_NULL_")
                                    && !c.contains("_anon_")
                                    && !c.contains("_EXPORT_")
                                    && !c.contains("_DES_")
                                    && !c.contains("_RC4_")
                                    && !c.contains("_MD5")) {
                                mergedCiphers.add(c);
                            }
                        }
                        if (!mergedCiphers.isEmpty()) {
                            sslSocket.setEnabledCipherSuites(mergedCiphers.toArray(new String[0]));
                        }
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Error enabling TLS protocols on socket", e);
            }
        }
        return socket;
    }

    /**
     * Configures TLS 1.2 and optional permissive certificate trust.
     * Android 4.4-6.0 (API < 24) lacks modern root certificates (ISRG Root X1, modern Cloudflare/Let's Encrypt CAs),
     * so permissive fallback defaults to true there, while API 24+ uses strict system validation unless opted in.
     */
    public static synchronized void configureSystemTls(boolean allowPermissiveFallback) {
        if (configuredOnce && lastPermissiveSetting == allowPermissiveFallback) {
            return;
        }
        try {
            if (allowPermissiveFallback) {
                TLSSocketFactory tlsSocketFactory = new TLSSocketFactory();
                HttpsURLConnection.setDefaultSSLSocketFactory(tlsSocketFactory);
                HttpsURLConnection.setDefaultHostnameVerifier(new HostnameVerifier() {
                    @Override
                    public boolean verify(String hostname, SSLSession session) {
                        return true;
                    }
                });
            } else {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                    HttpsURLConnection.setDefaultSSLSocketFactory(new TLSSocketFactory(null));
                } else {
                    HttpsURLConnection.setDefaultSSLSocketFactory(DEFAULT_SYSTEM_SOCKET_FACTORY);
                }
                HttpsURLConnection.setDefaultHostnameVerifier(DEFAULT_HOSTNAME_VERIFIER);
            }
            lastPermissiveSetting = allowPermissiveFallback;
            configuredOnce = true;
            Log.i(TAG, "TLS configured (permissive=" + allowPermissiveFallback + ", API " + Build.VERSION.SDK_INT + ")");
        } catch (Exception e) {
            Log.e(TAG, "Error configuring system TLS SSLSocketFactory", e);
        }
    }

    public static synchronized void enableTls12ForSystem() {
        if (!configuredOnce) {
            configureSystemTls(Build.VERSION.SDK_INT < Build.VERSION_CODES.N);
        }
    }
}
