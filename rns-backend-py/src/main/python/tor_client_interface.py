"""TorClientInterface - SOCKS5 proxy support for Reticulum TCP connections.

Subclasses TCPClientInterface so a TCP client can dial through a SOCKS5
proxy. The target is sent as a domain name, which is what a .onion needs:
the proxy resolves it.

Deployed as an RNS external interface module to {configdir}/interfaces/.

Configuration:
    [[Tor Hidden Service]]
      type = TorClientInterface
      enabled = yes
      target_host = abcdef1234567890.onion
      target_port = 4242
      proxy_host = 127.0.0.1
      proxy_port = 9050
"""

import struct
import socket
import platform

import RNS
from RNS.Interfaces.Interface import Interface
from RNS.Interfaces.TCPInterface import TCPClientInterface


class TorClientInterface(TCPClientInterface):
    INITIAL_CONNECT_TIMEOUT = 30  # Tor circuits are slower than direct TCP

    # Tor-appropriate keepalive settings (modeled on I2P values in upstream RNS)
    TOR_USER_TIMEOUT = 45
    TOR_PROBE_AFTER = 10
    TOR_PROBE_INTERVAL = 9
    TOR_PROBES = 5

    def __init__(self, owner, configuration, connected_socket=None):
        # Read the proxy before the parent stores the target. RNS 1.6 connects
        # later, from final_init, but the proxy still has to be on the instance
        # before that call.
        c = Interface.get_config_obj(configuration)
        self.proxy_host = c.get("proxy_host", "127.0.0.1")
        self.proxy_port = int(c.get("proxy_port", 9050))

        super().__init__(owner, configuration, connected_socket)

    def connect(self, initial=False):
        try:
            if initial:
                RNS.log(
                    f"Establishing Tor/SOCKS5 connection for {self} "
                    f"via {self.proxy_host}:{self.proxy_port}...",
                    RNS.LOG_DEBUG,
                )

            # Close previous socket to prevent resource leak during reconnect
            if self.socket is not None:
                try:
                    self.socket.close()
                except Exception:
                    pass
                self.socket = None

            # Resolve the proxy address (supports both IPv4 and IPv6 proxies)
            proxy_info = socket.getaddrinfo(
                self.proxy_host, self.proxy_port, proto=socket.IPPROTO_TCP
            )[0]
            proxy_family = proxy_info[0]
            proxy_address = proxy_info[4]

            self.socket = socket.socket(proxy_family, socket.SOCK_STREAM)
            self.socket.settimeout(TorClientInterface.INITIAL_CONNECT_TIMEOUT)
            self.socket.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            self.socket.connect(proxy_address)

            # SOCKS5 handshake — after this, socket is tunneled to target
            self._socks5_handshake()
            self.socket.settimeout(None)

            # Same post-connect step as TCPClientInterface.connect in RNS 1.6.
            if not self.kiss_framing:
                self.wants_tunnel = True
                self.remote_transport = None
                self.synthesis_received = False
                RNS.Transport.synthesize_tunnel(self)

            if initial:
                RNS.log(
                    f"Tor/SOCKS5 connection for {self} established "
                    f"to {self.target_ip}:{self.target_port}",
                    RNS.LOG_DEBUG,
                )

        except Exception as e:
            if self.socket is not None:
                try:
                    self.socket.close()
                except Exception:
                    pass
                self.socket = None

            if initial:
                RNS.log(
                    f"Initial Tor/SOCKS5 connection for {self} "
                    f"could not be established: {e}",
                    RNS.LOG_ERROR,
                )
                RNS.log(
                    "Leaving unconnected and retrying connection in "
                    f"{TCPClientInterface.RECONNECT_WAIT} seconds.",
                    RNS.LOG_ERROR,
                )
                return False
            else:
                raise e

        if platform.system() == "Linux":
            self.set_timeouts_linux()
        elif platform.system() == "Darwin":
            self.set_timeouts_osx()

        self.online = True
        self.writing = False
        self.never_connected = False

        return True

    def _recv_exact(self, n):
        """Read exactly n bytes from the socket, raising on premature close."""
        buf = b""
        while len(buf) < n:
            chunk = self.socket.recv(n - len(buf))
            if not chunk:
                raise ConnectionError(
                    "SOCKS5 proxy closed connection "
                    f"(received {len(buf)}/{n} bytes)"
                )
            buf += chunk
        return buf

    def _socks5_handshake(self):
        """SOCKS5 handshake. The target is a domain name, so the proxy resolves a .onion.

        No-auth covers a plain SOCKS5 proxy. Username/password (RFC 1929) is
        offered as well: when the proxy selects it, Tor isolates a circuit per
        interface. The username exchange runs only after that selection.
        """
        # Version 5, two methods: no-auth (0x00), then username/password (0x02).
        self.socket.sendall(bytes((5, 2, 0, 2)))
        resp = self._recv_exact(2)
        if resp[0] != 5 or resp[1] not in (0, 2):
            raise ConnectionError(
                "SOCKS5 proxy rejected the offered auth methods "
                f"(response: {resp.hex()})."
            )
        if resp[1] == 2:
            username = f"{self.target_ip}:{self.target_port}".encode("utf-8")[:255]
            password = b"x"  # Tor ignores the password
            self.socket.sendall(
                bytes((1, len(username))) + username + bytes((len(password),)) + password
            )
            auth = self._recv_exact(2)
            if auth[1] != 0:
                raise ConnectionError("SOCKS5 username/password auth failed")

        dest_host_bytes = self.target_ip.encode("utf-8")
        if len(dest_host_bytes) > 255:
            raise ConnectionError(
                "Target hostname too long for SOCKS5 "
                f"({len(dest_host_bytes)} bytes, max 255)"
            )
        dest_port_bytes = struct.pack("!H", self.target_port)
        self.socket.sendall(
            bytes((5, 1, 0, 3, len(dest_host_bytes))) + dest_host_bytes + dest_port_bytes
        )

        resp = self._recv_exact(4)
        if resp[1] != 0:
            error_codes = {
                0x01: "general SOCKS server failure",
                0x02: "connection not allowed by ruleset",
                0x03: "network unreachable",
                0x04: "host unreachable",
                0x05: "connection refused",
                0x06: "TTL expired",
                0x07: "command not supported",
                0x08: "address type not supported",
            }
            error_msg = error_codes.get(resp[1], f"unknown error (0x{resp[1]:02x})")
            raise ConnectionError(
                f"SOCKS5 connect to {self.target_ip}:{self.target_port} failed: {error_msg}"
            )

        atyp = resp[3]
        if atyp == 1:  # IPv4: 4 addr + 2 port
            self._recv_exact(6)
        elif atyp == 3:  # Domain: 1 len + domain + 2 port
            domain_len = self._recv_exact(1)[0]
            self._recv_exact(domain_len + 2)
        elif atyp == 4:  # IPv6: 16 addr + 2 port
            self._recv_exact(18)
        else:
            raise ConnectionError(
                f"SOCKS5 proxy returned unsupported address type: 0x{atyp:02x}"
            )

    def set_timeouts_linux(self):
        """Tor-appropriate TCP keepalive timeouts for Linux/Android."""
        self.socket.setsockopt(
            socket.IPPROTO_TCP,
            socket.TCP_USER_TIMEOUT,
            int(TorClientInterface.TOR_USER_TIMEOUT * 1000),
        )
        self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
        self.socket.setsockopt(
            socket.IPPROTO_TCP,
            socket.TCP_KEEPIDLE,
            int(TorClientInterface.TOR_PROBE_AFTER),
        )
        self.socket.setsockopt(
            socket.IPPROTO_TCP,
            socket.TCP_KEEPINTVL,
            int(TorClientInterface.TOR_PROBE_INTERVAL),
        )
        self.socket.setsockopt(
            socket.IPPROTO_TCP,
            socket.TCP_KEEPCNT,
            int(TorClientInterface.TOR_PROBES),
        )

    def set_timeouts_osx(self):
        """Tor-appropriate TCP keepalive timeouts for macOS."""
        TCP_KEEPIDLE = 0x10
        self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
        self.socket.setsockopt(
            socket.IPPROTO_TCP,
            TCP_KEEPIDLE,
            int(TorClientInterface.TOR_PROBE_AFTER),
        )

    def __str__(self):
        return f"TorClientInterface[{self.name}]"


# RNS external interface module convention
interface_class = TorClientInterface
