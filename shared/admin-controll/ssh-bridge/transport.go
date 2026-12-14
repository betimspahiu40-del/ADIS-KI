package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

type localAddress string

func (a localAddress) Network() string { return "adis-local" }
func (a localAddress) String() string  { return string(a) }

type streamConn struct {
	input  io.ReadCloser
	output io.WriteCloser
	close  sync.Once
}

func (c *streamConn) Read(p []byte) (int, error)  { return c.input.Read(p) }
func (c *streamConn) Write(p []byte) (int, error) { return c.output.Write(p) }
func (c *streamConn) Close() error {
	c.close.Do(func() { _ = c.input.Close(); _ = c.output.Close() })
	return nil
}
func (c *streamConn) LocalAddr() net.Addr              { return localAddress("stdin") }
func (c *streamConn) RemoteAddr() net.Addr             { return localAddress("stdout") }
func (c *streamConn) SetDeadline(time.Time) error      { return nil }
func (c *streamConn) SetReadDeadline(time.Time) error  { return nil }
func (c *streamConn) SetWriteDeadline(time.Time) error { return nil }

// Each side has its own append-only SSH byte stream in a fresh Sandbox exchange directory.
type fileConn struct {
	input, output *os.File
	peerDone      string
	selfDone      string
	startResult   string
	close         sync.Once
	closed        chan struct{}
	readDeadline  atomic.Int64
	writeDeadline atomic.Int64
}

func openFileTransport(dir string, client bool) (*fileConn, error) {
	read, write := "to-server", "to-client"
	peer, self := "client-closed", "server-closed"
	if client {
		read, write = write, read
		peer, self = self, peer
	}
	input, err := os.Open(filepath.Join(dir, read))
	if err != nil {
		return nil, err
	}
	output, err := os.OpenFile(filepath.Join(dir, write), os.O_WRONLY, 0600)
	if err != nil {
		_ = input.Close()
		return nil, err
	}
	return &fileConn{input: input, output: output, peerDone: filepath.Join(dir, peer),
		selfDone: filepath.Join(dir, self), closed: make(chan struct{})}, nil
}

func (c *fileConn) Read(p []byte) (int, error) {
	for {
		n, err := c.input.Read(p)
		if n > 0 || !errors.Is(err, io.EOF) {
			return n, err
		}
		if _, err := os.Stat(c.peerDone); err == nil {
			return 0, io.EOF
		}
		if c.startResult != "" {
			if details, err := os.ReadFile(c.startResult); err == nil {
				c.startResult = ""
				var launch struct {
					ExitCode int
					Output   string
				}
				if json.Unmarshal(details, &launch) == nil && launch.ExitCode != 0 {
					return 0, fmt.Errorf("Sandbox konnte den SSH-Helfer nicht starten: %s", strings.TrimSpace(launch.Output))
				}
			}
		}
		if expired(c.readDeadline.Load()) {
			return 0, os.ErrDeadlineExceeded
		}
		select {
		case <-c.closed:
			return 0, net.ErrClosed
		case <-time.After(15 * time.Millisecond):
		}
	}
}

func (c *fileConn) Write(p []byte) (int, error) {
	if expired(c.writeDeadline.Load()) {
		return 0, os.ErrDeadlineExceeded
	}
	n, err := c.output.Write(p)
	if err != nil {
		return n, err
	}
	return n, c.output.Sync()
}

func (c *fileConn) Close() error {
	c.close.Do(func() {
		close(c.closed)
		_ = c.output.Close()
		_ = os.WriteFile(c.selfDone, nil, 0600)
		_ = c.input.Close()
	})
	return nil
}

func (c *fileConn) LocalAddr() net.Addr  { return localAddress("file-exchange") }
func (c *fileConn) RemoteAddr() net.Addr { return localAddress("sandbox") }
func (c *fileConn) SetDeadline(at time.Time) error {
	_ = c.SetReadDeadline(at)
	return c.SetWriteDeadline(at)
}
func (c *fileConn) SetReadDeadline(at time.Time) error {
	c.readDeadline.Store(deadline(at))
	return nil
}
func (c *fileConn) SetWriteDeadline(at time.Time) error {
	c.writeDeadline.Store(deadline(at))
	return nil
}
func deadline(at time.Time) int64 {
	if at.IsZero() {
		return 0
	}
	return at.UnixNano()
}
func expired(at int64) bool { return at != 0 && time.Now().UnixNano() >= at }
