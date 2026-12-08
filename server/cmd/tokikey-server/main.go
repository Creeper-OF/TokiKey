package main

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"

	"tokikey-server/internal/api"
	"tokikey-server/internal/store"
	"tokikey-server/internal/tlsman"
)

const version = "1.4.0"

func envOr(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}

func defaultDataPath() string {
	if v := os.Getenv("TOKIKEY_DATA"); v != "" {
		return v
	}
	if pkgVar := os.Getenv("TRIM_PKGVAR"); pkgVar != "" {
		return filepath.Join(pkgVar, "data", "tokikey-server.json")
	}
	return "./tokikey-server.json"
}

func parseListenPort(addr string) int {
	_, portStr, err := net.SplitHostPort(addr)
	if err != nil {
		return 18720
	}
	p, err := strconv.Atoi(portStr)
	if err != nil || p <= 0 {
		return 18720
	}
	return p
}

func randomToken() (string, error) {
	buf := make([]byte, 24)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return "tk_" + hex.EncodeToString(buf), nil
}

func main() {
	addr := flag.String("addr", envOr("TOKIKEY_ADDR", ":18720"), "HTTP listen address")
	socketPath := flag.String("socket", os.Getenv("TOKIKEY_SOCKET"), "Optional Unix domain socket path for fnOS desktop gateway")
	dataPath := flag.String("data", defaultDataPath(), "Path to sync store file")
	tokenFlag := flag.String("token", os.Getenv("TOKIKEY_TOKEN"), "Bearer sync token (auto-generated on first boot if empty)")
	tlsAddrFlag := flag.String("tls-addr", os.Getenv("TOKIKEY_TLS_ADDR"), "Optional HTTPS listen address (e.g. :18721)")
	tlsCertFlag := flag.String("tls-cert", os.Getenv("TOKIKEY_TLS_CERT"), "Optional TLS certificate PEM path")
	tlsKeyFlag := flag.String("tls-key", os.Getenv("TOKIKEY_TLS_KEY"), "Optional TLS private key PEM path")
	flag.Parse()

	st, err := store.Open(*dataPath)
	if err != nil {
		log.Fatalf("failed to open sync store %q: %v", *dataPath, err)
	}

	token, needsGen, err := st.EnsureToken(*tokenFlag)
	if err != nil {
		log.Fatalf("failed to initialize sync token: %v", err)
	}
	if needsGen {
		token, err = randomToken()
		if err != nil {
			log.Fatalf("failed to generate sync token: %v", err)
		}
		if err := st.SaveGeneratedToken(token); err != nil {
			log.Fatalf("failed to persist generated sync token: %v", err)
		}
		fmt.Printf("[TokiKey] First boot generated sync token: %s\n", token)
		fmt.Printf("[TokiKey] Copy this token into your TokiKey client Sync Settings.\n")
	}

	apiSrv := &api.Server{
		Store:       st,
		Token:       token,
		Version:     version,
		ServicePort: parseListenPort(*addr),
	}
	handler := apiSrv.Handler()

	tlsMgr := tlsman.New(handler)
	apiSrv.TLSManager = tlsMgr

	siteCfg := st.GetSiteSettings()
	bootTLS := siteCfg.TLS
	if !bootTLS.Enabled && *tlsCertFlag != "" && *tlsKeyFlag != "" {
		bootTLS.Enabled = true
		bootTLS.Source = "path"
		bootTLS.CertPath = *tlsCertFlag
		bootTLS.KeyPath = *tlsKeyFlag
		if *tlsAddrFlag != "" {
			bootTLS.Addr = *tlsAddrFlag
		}
	}
	if bootTLS.Enabled {
		if err := tlsMgr.Apply(bootTLS); err != nil {
			log.Printf("[WARN] HTTPS failed to start on boot (%v); HTTP and fnOS unix socket remain active so you can fix TLS in Web Console.", err)
		}
	}

	srv := &http.Server{
		Addr:              *addr,
		Handler:           handler,
		ReadHeaderTimeout: 10 * time.Second,
	}

	go func() {
		log.Printf("TokiKey Sync Server v%s listening on %s (data: %s)", version, *addr, *dataPath)
		if !st.IsInitialized() {
			log.Printf("Web Console first-boot setup ready at http://127.0.0.1:%d/ (first visitor sets super-admin)", apiSrv.ServicePort)
		}
		if err := srv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Fatalf("server error: %v", err)
		}
	}()

	var unixSrv *http.Server
	if *socketPath != "" {
		_ = os.Remove(*socketPath)
		ln, err := net.Listen("unix", *socketPath)
		if err != nil {
			log.Fatalf("failed to listen on unix socket %q: %v", *socketPath, err)
		}
		_ = os.Chmod(*socketPath, 0o666)
		unixSrv = &http.Server{
			Handler:           handler,
			ReadHeaderTimeout: 10 * time.Second,
		}
		go func() {
			log.Printf("TokiKey fnOS desktop unix gateway listening on %s", *socketPath)
			if err := unixSrv.Serve(ln); err != nil && err != http.ErrServerClosed {
				log.Printf("unix gateway error: %v", err)
			}
		}()
	}

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = srv.Shutdown(ctx)
	tlsMgr.Shutdown(ctx)
	if unixSrv != nil {
		_ = unixSrv.Shutdown(ctx)
		_ = os.Remove(*socketPath)
	}
	log.Println("TokiKey Sync Server stopped cleanly.")
}
