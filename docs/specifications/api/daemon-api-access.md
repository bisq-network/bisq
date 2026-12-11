# Daemon API access

## Scope

This specification covers who can reach the gRPC API of the Bisq v1 daemon and the password that
the API requires. The desktop application does not start the API.

## Rules

- The daemon does not start without an API password. If `--apiPassword` is empty or blank, it stops
  at startup with a configuration error, before it starts the network or the wallet.
- The API accepts a call only if its `password` header equals the API password.
- The API listens on `127.0.0.1` and `::1` unless `--apiHost` sets another address. If `--apiHost` is
  one of these addresses, or a name that resolves to one of them such as `localhost`, the daemon
  listens on the API port of both. If the host does not have the other address, for example a host
  without IPv6, the daemon listens on the given address only and logs this at startup. If the port is
  in use on either address, the API does not start.
- The daemon does not start if it cannot tell whether another process can listen on the other
  address: if its JVM runs with `-Djava.net.preferIPv4Stack=true`, it cannot use `::1`, although
  other processes of the host can, and if listening there fails for another reason than a missing
  address, for example a lack of file descriptors. The daemon also does not start if `--apiPort` is 0 on one of these
  addresses, because each address would get another free port. It stops at startup with a
  configuration error.
- On any other address, also another loopback address such as `127.0.0.2`, the daemon listens on that
  address only. On an address that is not a loopback address it logs a warning at startup.
- The CLI connects to `127.0.0.1` unless `--host` sets another host.
- A failed `unlockwallet`, with a wrong wallet password, does not change the lock state of the
  wallet: a locked wallet stays locked, and an unlocked wallet keeps the key and the timeout of its
  last unlock.

The API can send funds, take offers and set the wallet password, and the wallet is not encrypted by
default. Without a password, every process that can reach the port could do so. The API has no TLS:
on a non-loopback address the password and all calls cross the network in clear text, and every
host that can reach the address can try passwords. A loopback address is reachable only from the
same machine. For remote use, an SSH tunnel to the loopback address keeps the password off the
network.

Listening on an address does not authenticate the daemon to its clients: a client sends the password
to whichever process accepts its connection. The name `localhost` resolves to both loopback
addresses, `127.0.0.1` and `::1`, and a client can try `::1` first or after `127.0.0.1` refused the
connection. Another local process can listen on the API port of an address on which the daemon does
not listen. If the daemon held only `127.0.0.1`, such a process could listen on `::1` and collect the
password of every client that addresses the API as `localhost` and tries `::1`
(api-ipv6-loopback-bind). So the daemon holds both addresses, as it did up to v1.10.11, when it
listened on all addresses. The CLI connects to the default address of the daemon instead of
`localhost`, so it does not depend on the order in which the resolver returns the addresses, and does
not try `::1` when the daemon cannot listen there.

## Known gaps

- Failed password attempts are not limited, and the password is not compared in constant time.
- Every local process of any user of the machine can reach the loopback address.
- If the JVM of the daemon cannot use IPv6 although `-Djava.net.preferIPv4Stack=true` is not set,
  the daemon listens on `127.0.0.1` only and logs a warning. Without IPv6 the JVM cannot tell whether
  other processes can listen on `::1`. A JVM decides at its start that it cannot use IPv6 if the host
  cannot create an IPv6 socket, so this happens only if the daemon cannot create one and other
  processes can, for example in a sandbox that denies IPv6 sockets to the daemon only.
- While the daemon does not listen on the API port, for example while it is stopped or restarts, or
  when its API did not start, any local process can listen there and collect the password of a client
  that connects. Removing this needs a channel on which the client can verify the daemon, for example
  a Unix domain socket in the owner-only data directory or TLS with a certificate pinned from it.

## Compatibility

Up to v1.10.11 the daemon started without a password and listened on all interfaces, and a failed
`unlockwallet` left the wallet unlocked with the wrong key. An operator who
started it without a password must now set `--apiPassword`. An operator who calls the API from
another host must now set `--apiHost` or use a tunnel. As up to v1.10.11, the API does not start if
another program listens on the API port of `127.0.0.1` or `::1`. An operator who starts the daemon
with `-Djava.net.preferIPv4Stack=true`, or with `--apiPort=0` on a loopback address, must now remove
the option.

Up to v1.10.11 the CLI connected to `localhost`. A user who reaches the daemon only on `::1`, for
example through a tunnel, must now set `--host`.
