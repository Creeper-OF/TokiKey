FROM golang:1.22-alpine AS builder
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/tokikey-server ./cmd/tokikey-server

FROM alpine:3.20
RUN apk add --no-cache ca-certificates tzdata
WORKDIR /data
COPY --from=builder /out/tokikey-server /usr/local/bin/tokikey-server
ENV TOKIKEY_ADDR=:18720 \
    TOKIKEY_DATA=/data/tokikey-server.json
EXPOSE 18720
VOLUME ["/data"]
ENTRYPOINT ["/usr/local/bin/tokikey-server"]
