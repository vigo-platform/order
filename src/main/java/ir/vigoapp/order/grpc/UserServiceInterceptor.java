package ir.vigoapp.order.grpc;

import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

final class UserServiceInterceptor implements ServerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(UserServiceInterceptor.class);
    private static final int URI_SAN = 6;
    private final String userIdentity;

    UserServiceInterceptor(String userIdentity) {
        this.userIdentity = userIdentity;
    }

    @Override
    public <Req, Res> ServerCall.Listener<Req> interceptCall(ServerCall<Req, Res> call, Metadata headers,
                                                              ServerCallHandler<Req, Res> next) {
        try {
            SSLSession tls = call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION);
            if (tls == null || !(tls.getPeerCertificates()[0] instanceof X509Certificate leaf)) {
                return reject(call, Status.UNAUTHENTICATED);
            }
            leaf.checkValidity();
            var names = leaf.getSubjectAlternativeNames();
            if (names == null || names.stream().noneMatch(name -> name.size() == 2
                    && Integer.valueOf(URI_SAN).equals(name.getFirst()) && userIdentity.equals(name.get(1)))) {
                return reject(call, Status.PERMISSION_DENIED);
            }
        } catch (SSLPeerUnverifiedException | CertificateException failure) {
            return reject(call, Status.UNAUTHENTICATED);
        }
        return next.startCall(call, headers);
    }

    private static <Req, Res> ServerCall.Listener<Req> reject(ServerCall<Req, Res> call, Status status) {
        log.atWarn().addKeyValue("event", "grpc_access_denied").addKeyValue("result", "REJECTED")
                .addKeyValue("grpc_method", call.getMethodDescriptor().getFullMethodName())
                .addKeyValue("grpc_status", status.getCode()).log("Order gRPC request requires the User service identity.");
        call.close(status.withDescription("User service client certificate required"), new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
