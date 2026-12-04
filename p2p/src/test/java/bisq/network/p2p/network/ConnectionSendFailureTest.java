/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.network.p2p.network;

import bisq.network.p2p.peers.keepalive.messages.Ping;

import bisq.common.UserThread;
import bisq.common.proto.network.NetworkProtoResolver;

import com.google.common.base.Throwables;

import java.net.Socket;
import java.net.SocketException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import org.slf4j.LoggerFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConnectionSendFailureTest {
    private final MessageListener messageListener = mock(MessageListener.class);
    private final ConnectionListener connectionListener = mock(ConnectionListener.class);
    private final NetworkProtoResolver networkProtoResolver = mock(NetworkProtoResolver.class);

    @BeforeEach
    void setUp() {
        UserThread.resetForTests();
    }

    @AfterEach
    void tearDown() {
        UserThread.resetForTests();
    }

    @Test
    void sendingOnAStoppedConnectionFails() throws IOException {
        Connection connection = connection(new ByteArrayInputStream(new byte[0]), OutputStream.nullOutputStream());
        verify(connectionListener, timeout(2000)).onDisconnect(any(), same(connection));

        ConnectionClosedException failure = assertThrows(ConnectionClosedException.class,
                () -> connection.sendMessage(new Ping(1, 0)));
        assertSame(connection, failure.getConnection());
    }

    // The failure names the connection, which is stopped when the sender learns of it, so its disconnect accounts
    // for the peer fault.
    @Test
    void aFailedWriteClosesTheConnectionBeforeReportingIt() throws IOException {
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new SocketException("Connection reset");
            }
        };
        Connection connection = connection(new OpenInputStream(), broken);

        ConnectionClosedException failure = assertThrows(ConnectionClosedException.class,
                () -> connection.sendMessage(new Ping(1, 0)));
        assertSame(connection, failure.getConnection());
        assertTrue(connection.isStopped());
    }

    @Test
    void shutdownDuringAWriteReportsAnUnwrittenMessage() throws Exception {
        BlockingOutputStream output = new BlockingOutputStream();
        Connection connection = connection(new OpenInputStream(), output);
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<Void> send = executor.submit(() -> {
                connection.sendMessage(new Ping(1, 0));
                return null;
            });
            try {
                assertTrue(output.writing.await(5, TimeUnit.SECONDS));
                connection.shutDown(CloseConnectionReason.SOCKET_CLOSED);
            } finally {
                output.release.countDown();
            }

            ExecutionException failure = assertThrows(ExecutionException.class, () -> send.get(5, TimeUnit.SECONDS));
            assertInstanceOf(SocketException.class, Throwables.getRootCause(failure));
            ConnectionClosedException closed = assertInstanceOf(ConnectionClosedException.class, failure.getCause());
            assertSame(connection, closed.getConnection());
            assertTrue(connection.isStopped());
        }
    }

    // The close message is a courtesy. A close by another path while it is written is expected and must not show
    // up as an error in the log of the user.
    @Test
    void aCloseMessageInterruptedByAnotherCloseIsNotLoggedAsAnError() throws Exception {
        BlockingOutputStream outputStream = new BlockingOutputStream();
        Logger logger = (Logger) LoggerFactory.getLogger(Connection.class.getPackageName());
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Connection connection = connection(new OpenInputStream(), outputStream);
            CountDownLatch closed = new CountDownLatch(1);

            connection.shutDown(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN, closed::countDown);
            assertTrue(outputStream.writing.await(5, TimeUnit.SECONDS));
            connection.shutDown(CloseConnectionReason.SOCKET_CLOSED);
            outputStream.release.countDown();

            // The thread sending the close message completes the close after its last log entry
            assertTrue(closed.await(5, TimeUnit.SECONDS));
            verify(connectionListener).onDisconnect(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                    same(connection));
            assertTrue(appender.list.stream().noneMatch(event -> event.getLevel() == Level.ERROR),
                    () -> appender.list.toString());
        } finally {
            logger.detachAppender(appender);
        }
    }

    // Any other failure points to a bug, so it keeps the error and its stack trace.
    @Test
    void anUnexpectedFailureOfTheCloseMessageIsLoggedAsAnError() throws Exception {
        OutputStream outputStream = new OutputStream() {
            @Override
            public void write(int b) {
                throw new IllegalStateException("Unexpected failure");
            }
        };
        Logger logger = (Logger) LoggerFactory.getLogger(Connection.class.getPackageName());
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Connection connection = connection(new OpenInputStream(), outputStream);
            CountDownLatch closed = new CountDownLatch(1);

            connection.shutDown(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN, closed::countDown);

            assertTrue(closed.await(5, TimeUnit.SECONDS));
            assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.ERROR &&
                    event.getFormattedMessage().equals("Close message not sent") &&
                    event.getThrowableProxy() != null), () -> appender.list.toString());
        } finally {
            logger.detachAppender(appender);
        }
    }

    private Connection connection(InputStream inputStream, OutputStream outputStream) throws IOException {
        Socket socket = mock(Socket.class);
        when(socket.getInputStream()).thenReturn(inputStream);
        when(socket.getOutputStream()).thenReturn(outputStream);
        return new Connection(socket, messageListener, connectionListener, null, networkProtoResolver, null);
    }

    // A stream of a peer which sends nothing until the connection closes it
    private static final class OpenInputStream extends InputStream {
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public int read() throws IOException {
            try {
                closed.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
            return -1;
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    // A write which blocks until released and then fails like a write on a closed socket
    private static final class BlockingOutputStream extends OutputStream {
        private final CountDownLatch writing = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void write(int b) throws IOException {
            writing.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new SocketException("Socket closed");
        }
    }
}
