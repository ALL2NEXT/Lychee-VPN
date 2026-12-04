//go:build android || linux || darwin

package tunfd

import (
	"bufio"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"testing"
	"time"

	"golang.org/x/sys/unix"
)

func TestReceive(t *testing.T) {
	for _, count := range []int{0, 1, 2} {
		t.Run(fmt.Sprintf("%d-descriptors", count), func(t *testing.T) {
			var path string
			if runtime.GOOS == "android" {
				// Android's runners connect to abstract sockets; the shell cannot bind a pathname under /data/local/tmp.
				path = fmt.Sprintf("@tunfd-test-%d-%d", os.Getpid(), count)
			} else {
				path = filepath.Join(t.TempDir(), "tun.sock")
			}
			listener, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
			if err != nil {
				t.Fatal(err)
			}
			defer listener.Close()
			source, sink, err := os.Pipe()
			if err != nil {
				t.Fatal(err)
			}
			defer source.Close()
			defer sink.Close()
			const token = "test-session-token"
			sent := make(chan error, 1)
			go func() {
				sent <- sendTestResponse(listener, token, int(source.Fd()), count)
			}()

			fd, err := Receive(path, token)
			if fd >= 0 {
				defer unix.Close(fd)
			}
			if sendErr := <-sent; sendErr != nil {
				t.Fatal(sendErr)
			}
			if count != 1 {
				if err == nil || fd >= 0 {
					t.Fatalf("accepted %d descriptors", count)
				}
				return
			}
			if err != nil {
				t.Fatal(err)
			}
			if err := source.Close(); err != nil {
				t.Fatal(err)
			}
			if _, err := sink.Write([]byte{42}); err != nil {
				t.Fatal(err)
			}
			var data [1]byte
			if n, err := unix.Read(fd, data[:]); n != 1 || data[0] != 42 || err != nil {
				t.Fatalf("received descriptor failed to read the pipe: n=%d data=%v err=%v", n, data, err)
			}
		})
	}
}

func sendTestResponse(listener *net.UnixListener, token string, source, count int) error {
	conn, err := listener.AcceptUnix()
	if err != nil {
		return err
	}
	defer conn.Close()
	if err := conn.SetDeadline(time.Now().Add(2 * time.Second)); err != nil {
		return err
	}
	line, err := bufio.NewReader(conn).ReadString('\n')
	if err != nil {
		return err
	}
	if line != "TUN "+token+"\n" {
		return fmt.Errorf("unexpected control request")
	}
	var rights []byte
	if count > 0 {
		fds := make([]int, count)
		for i := range fds {
			fds[i] = source
		}
		rights = unix.UnixRights(fds...)
	}
	n, _, err := conn.WriteMsgUnix([]byte{1}, rights, nil)
	if err == nil && n != 1 {
		return io.ErrShortWrite
	}
	return err
}
