//go:build android || linux || darwin

package tunfd

import (
	"errors"
	"fmt"
	"net"
	"time"

	"golang.org/x/sys/unix"
)

// Receive requests the VPN service's TUN descriptor. The caller owns the received copy.
func Receive(path, token string) (int, error) {
	conn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		return -1, err
	}
	defer conn.Close()
	if err := conn.SetDeadline(time.Now().Add(5 * time.Second)); err != nil {
		return -1, err
	}
	if _, err := fmt.Fprintf(conn, "TUN %s\n", token); err != nil {
		return -1, err
	}

	var ack [1]byte
	control := make([]byte, unix.CmsgSpace(4))
	n, controlSize, flags, _, err := conn.ReadMsgUnix(ack[:], control)
	if err != nil {
		return -1, err
	}
	messages, err := unix.ParseSocketControlMessage(control[:controlSize])
	if err != nil {
		return -1, err
	}
	var fds []int
	for _, message := range messages {
		if message.Header.Level == unix.SOL_SOCKET && message.Header.Type == unix.SCM_RIGHTS {
			rights, err := unix.ParseUnixRights(&message)
			if err == nil {
				fds = append(fds, rights...)
			}
		}
	}
	if n != 1 || ack[0] != 1 || flags&(unix.MSG_CTRUNC|unix.MSG_TRUNC) != 0 ||
		len(messages) != 1 || len(fds) != 1 {
		for _, fd := range fds {
			_ = unix.Close(fd)
		}
		return -1, errors.New("invalid Android TUN descriptor response")
	}
	unix.CloseOnExec(fds[0])
	return fds[0], nil
}
