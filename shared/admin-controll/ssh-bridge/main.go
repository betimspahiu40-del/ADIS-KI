package main

import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"golang.org/x/crypto/ssh"
)

const (
	controlUser = "adis-control"
	maxScript   = 1 << 20
	sessionTime = 3 * time.Minute
)

func main() {
	if err := run(os.Args[1:]); err != nil {
		var remote *ssh.ExitError
		if errors.As(err, &remote) {
			os.Exit(remote.ExitStatus())
		}
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run(args []string) error {
	if len(args) == 2 && args[0] == "serve-stdio" {
		return serve(&streamConn{input: os.Stdin, output: os.Stdout}, args[1])
	}
	if len(args) == 2 && args[0] == "serve-files" {
		conn, err := openFileTransport(args[1], false)
		if err != nil {
			return err
		}
		return serve(conn, args[1])
	}
	if len(args) < 4 || args[0] != "client" {
		return errors.New("Ungültiger ADIS-SSH-Aufruf")
	}
	var containerID string
	switch args[1] {
	case "sandbox":
		if len(args) != 4 {
			return errors.New("Ungültiger Sandbox-SSH-Aufruf")
		}
	case "container":
		if len(args) != 5 || len(args[4]) != 64 {
			return errors.New("Verifizierte Docker-Container-ID fehlt")
		}
		if _, err := hex.DecodeString(args[4]); err != nil {
			return errors.New("Ungültige Docker-Container-ID")
		}
		containerID = args[4]
	default:
		return errors.New("Unbekanntes SSH-Ziel")
	}
	script, err := io.ReadAll(io.LimitReader(os.Stdin, maxScript+1))
	if err != nil {
		return err
	}
	if len(script) > maxScript || len(bytes.TrimSpace(script)) == 0 {
		return errors.New("Das Skript muss zwischen 1 Byte und 1 MiB groß sein")
	}
	if args[3] != "cmd" && args[3] != "powershell" {
		return errors.New("Unbekannte Shell")
	}
	return runClient(args[1], args[2], args[3], containerID, script)
}

func runClient(target, inbox, shell, containerID string, script []byte) error {
	ctx, cancel := context.WithTimeout(context.Background(), sessionTime)
	defer cancel()
	dir, err := os.MkdirTemp(inbox, "ssh-")
	if err != nil {
		return err
	}
	defer cleanSession(dir)
	config, err := prepareSession(dir)
	if err != nil {
		return err
	}

	var transport net.Conn
	if target == "sandbox" {
		transport, err = startSandbox(dir)
	} else {
		var process *exec.Cmd
		transport, process, err = startContainer(ctx, dir, containerID)
		if process != nil {
			defer func() {
				cancel()
				_ = process.Wait()
			}()
		}
	}
	if err != nil {
		return err
	}
	defer transport.Close()
	stop := context.AfterFunc(ctx, func() { _ = transport.Close() })
	defer stop()

	conn, channels, requests, err := ssh.NewClientConn(transport, target, config)
	if err != nil {
		return fmt.Errorf("SSH-Verbindung zu %s fehlgeschlagen: %w", target, err)
	}
	client := ssh.NewClient(conn, channels, requests)
	defer client.Close()
	session, err := client.NewSession()
	if err != nil {
		return err
	}
	defer session.Close()
	session.Stdin = bytes.NewReader(script)
	session.Stdout = os.Stdout
	session.Stderr = os.Stderr
	return session.Run(shell)
}

func prepareSession(dir string) (*ssh.ClientConfig, error) {
	_, hostKey, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	encodedHostKey, err := x509.MarshalPKCS8PrivateKey(hostKey)
	if err != nil {
		return nil, err
	}
	host, err := ssh.NewSignerFromKey(hostKey)
	if err != nil {
		return nil, err
	}
	_, clientKey, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	client, err := ssh.NewSignerFromKey(clientKey)
	if err != nil {
		return nil, err
	}
	if err := os.WriteFile(filepath.Join(dir, "host.pem"), pem.EncodeToMemory(&pem.Block{
		Type: "PRIVATE KEY", Bytes: encodedHostKey,
	}), 0600); err != nil {
		return nil, err
	}
	if err := os.WriteFile(filepath.Join(dir, "client.pub"), ssh.MarshalAuthorizedKey(client.PublicKey()), 0600); err != nil {
		return nil, err
	}
	executable, err := os.Executable()
	if err != nil {
		return nil, err
	}
	binary, err := os.ReadFile(executable)
	if err != nil {
		return nil, err
	}
	if err := os.WriteFile(filepath.Join(dir, "bridge.exe"), binary, 0700); err != nil {
		return nil, err
	}
	return &ssh.ClientConfig{
		User:            controlUser,
		Auth:            []ssh.AuthMethod{ssh.PublicKeys(client)},
		HostKeyCallback: ssh.FixedHostKey(host.PublicKey()),
	}, nil
}

func startSandbox(dir string) (net.Conn, error) {
	for _, file := range []string{"to-server", "to-client"} {
		if err := os.WriteFile(filepath.Join(dir, file), nil, 0600); err != nil {
			return nil, err
		}
	}
	transport, err := openFileTransport(dir, true)
	if err != nil {
		return nil, err
	}
	resultFile, err := queueSandboxServer(dir)
	if err != nil {
		_ = transport.Close()
		return nil, err
	}
	transport.startResult = resultFile
	return transport, nil
}

func queueSandboxServer(dir string) (string, error) {
	var id [16]byte
	if _, err := rand.Read(id[:]); err != nil {
		return "", err
	}
	request := filepath.Join(filepath.Dir(dir), hex.EncodeToString(id[:]))
	guest := `C:\Control\` + filepath.Base(dir)
	job := map[string]string{
		"kind":    "powershell",
		"command": "Start-Process -FilePath '" + guest + "\\bridge.exe' -ArgumentList @('serve-files','" + guest + "') -WindowStyle Hidden",
	}
	encoded, err := json.Marshal(job)
	if err != nil {
		return "", err
	}
	if err := os.WriteFile(request+".tmp", encoded, 0600); err != nil {
		return "", err
	}
	if err := os.Rename(request+".tmp", request+".request"); err != nil {
		return "", err
	}
	return request + ".result", nil
}

func startContainer(ctx context.Context, dir, containerID string) (net.Conn, *exec.Cmd, error) {
	guest := `C:\Control\` + filepath.Base(dir)
	process := exec.CommandContext(ctx, "docker.exe", "exec", "-i", containerID, guest+"\\bridge.exe", "serve-stdio", guest)
	process.Stderr = os.Stderr
	input, err := process.StdoutPipe()
	if err != nil {
		return nil, nil, err
	}
	output, err := process.StdinPipe()
	if err != nil {
		_ = input.Close()
		return nil, nil, err
	}
	if err := process.Start(); err != nil {
		_ = input.Close()
		_ = output.Close()
		return nil, nil, err
	}
	return &streamConn{input: input, output: output}, process, nil
}

func cleanSession(dir string) {
	for _, file := range []string{"to-server", "to-client", "client-closed", "server-closed", "client.pub", "host.pem", "bridge.exe"} {
		_ = os.Remove(filepath.Join(dir, file))
	}
	_ = os.Remove(dir)
}

func serve(transport net.Conn, dir string) error {
	defer transport.Close()
	_ = transport.SetDeadline(time.Now().Add(sessionTime))
	privateKey, err := os.ReadFile(filepath.Join(dir, "host.pem"))
	if err != nil {
		return err
	}
	host, err := ssh.ParsePrivateKey(privateKey)
	if err != nil {
		return err
	}
	authorizedBytes, err := os.ReadFile(filepath.Join(dir, "client.pub"))
	if err != nil {
		return err
	}
	authorized, _, _, _, err := ssh.ParseAuthorizedKey(authorizedBytes)
	if err != nil {
		return err
	}
	config := &ssh.ServerConfig{PublicKeyCallback: func(conn ssh.ConnMetadata, key ssh.PublicKey) (*ssh.Permissions, error) {
		if conn.User() != controlUser || !bytes.Equal(authorized.Marshal(), key.Marshal()) {
			return nil, errors.New("SSH-Schlüssel nicht autorisiert")
		}
		return nil, nil
	}}
	config.AddHostKey(host)
	connection, channels, requests, err := ssh.NewServerConn(transport, config)
	if err != nil {
		return err
	}
	defer connection.Close()
	go ssh.DiscardRequests(requests)
	for open := range channels {
		if open.ChannelType() != "session" {
			_ = open.Reject(ssh.UnknownChannelType, "Nur SSH-Skriptsitzungen sind verfügbar")
			continue
		}
		channel, requests, err := open.Accept()
		if err != nil {
			return err
		}
		return serveScript(channel, requests)
	}
	return nil
}

func serveScript(channel ssh.Channel, requests <-chan *ssh.Request) error {
	defer channel.Close()
	for request := range requests {
		var payload struct{ Shell string }
		if request.Type != "exec" || ssh.Unmarshal(request.Payload, &payload) != nil ||
			(payload.Shell != "cmd" && payload.Shell != "powershell") {
			_ = request.Reply(false, nil)
			continue
		}
		if err := request.Reply(true, nil); err != nil {
			return err
		}
		exitCode := runGuestScript(channel, payload.Shell)
		_, err := channel.SendRequest("exit-status", false, ssh.Marshal(struct{ Status uint32 }{uint32(exitCode)}))
		return err
	}
	return nil
}

func runGuestScript(channel ssh.Channel, shell string) int {
	script, err := io.ReadAll(io.LimitReader(channel, maxScript+1))
	if err != nil || len(script) > maxScript {
		fmt.Fprintln(channel.Stderr(), "SSH-Skript konnte nicht vollständig gelesen werden")
		return 1
	}
	system := filepath.Join(os.Getenv("SystemRoot"), "System32")
	extension, binary := ".cmd", filepath.Join(system, "cmd.exe")
	header := []byte("@echo off\r\nchcp 65001 >nul\r\n")
	if shell == "powershell" {
		extension = ".ps1"
		binary = filepath.Join(system, "WindowsPowerShell", "v1.0", "powershell.exe")
		header = []byte("\xef\xbb\xbf[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\r\n")
	}
	file, err := os.CreateTemp("", "adis-command-*"+extension)
	if err != nil {
		fmt.Fprintln(channel.Stderr(), err)
		return 1
	}
	defer os.Remove(file.Name())
	body := strings.ReplaceAll(strings.ReplaceAll(string(script), "\r\n", "\n"), "\n", "\r\n")
	_, writeErr := file.Write(append(header, []byte(body)...))
	closeErr := file.Close()
	if writeErr != nil || closeErr != nil {
		fmt.Fprintln(channel.Stderr(), errors.Join(writeErr, closeErr))
		return 1
	}
	args := []string{"/D", "/C", file.Name()}
	if shell == "powershell" {
		args = []string{"-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", file.Name()}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	process := exec.CommandContext(ctx, binary, args...)
	process.Stdout = channel
	process.Stderr = channel.Stderr()
	if err := process.Run(); err != nil {
		var exit *exec.ExitError
		if errors.As(err, &exit) && ctx.Err() == nil && exit.ExitCode() >= 0 {
			return exit.ExitCode()
		}
		fmt.Fprintln(channel.Stderr(), err)
		return 1
	}
	return 0
}
