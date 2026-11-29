"""Port picking in desktop_app: paired phones only know the preferred port."""
import socket

import desktop_app


def _listener() -> socket.socket:
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(("127.0.0.1", 0))
    s.listen(1)
    return s


def _free_port() -> int:
    s = _listener()
    port = s.getsockname()[1]
    s.close()
    return port


def test_free_preferred_port_is_used():
    port = _free_port()
    assert desktop_app._find_free_port(port, wait_s=0) == port


def test_busy_preferred_port_falls_back_after_waiting():
    busy = _listener()
    port = busy.getsockname()[1]
    sleeps = []
    try:
        got = desktop_app._find_free_port(port, wait_s=1.0, sleep=sleeps.append,
                                          clock=lambda: 0.0 if len(sleeps) < 4 else 2.0)
    finally:
        busy.close()
    assert got != port
    assert len(sleeps) == 4  # it waited before giving up


def test_preferred_port_freed_while_waiting_is_used():
    busy = _listener()
    port = busy.getsockname()[1]

    def fake_sleep(_s):
        busy.close()  # the old app finishes quitting

    assert desktop_app._find_free_port(port, wait_s=5.0, sleep=fake_sleep) == port


def test_time_wait_connections_do_not_block_the_port():
    srv = _listener()
    port = srv.getsockname()[1]
    client = socket.create_connection(("127.0.0.1", port))
    conn, _ = srv.accept()
    conn.close()  # server side closes first -> its end sits in TIME_WAIT on `port`
    client.recv(1)
    client.close()
    srv.close()
    assert desktop_app._port_is_free("127.0.0.1", port) == port
