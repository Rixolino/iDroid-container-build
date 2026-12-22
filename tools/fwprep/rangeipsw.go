// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// rangeIPSW is an io.ReaderAt over an HTTP URL: the IPSW read in place, by ranges.
// fwprep's local-IPSW path (parseLocalIPSW + AEA segment decryption + APFS extraction)
// only ever touches the blocks of the paths it extracts, so with the slim filter most
// of the 11 GB archive is never fetched: the fetched counter at the end of an install
// says how much actually came over the wire. Reads are serialized through one block
// cache (4 MiB blocks, wire-bound anyway); the counter is atomic for the log line.
type rangeIPSW struct {
	url     string
	size    int64
	client  *http.Client
	mu      sync.Mutex
	blocks  map[int64][]byte
	fetched atomic.Int64
}

const rangeBlockSize = 4 << 20

func openRangeIPSW(url string) (*rangeIPSW, error) {
	client := &http.Client{Timeout: 120 * time.Second}
	size, err := remoteSize(client, url)
	if err != nil {
		return nil, err
	}
	return &rangeIPSW{url: url, size: size, client: client, blocks: map[int64][]byte{}}, nil
}

func remoteSize(client *http.Client, url string) (int64, error) {
	req, err := http.NewRequest(http.MethodHead, url, nil)
	if err != nil {
		return 0, err
	}
	resp, err := client.Do(req)
	if err == nil && resp.StatusCode == http.StatusOK && resp.ContentLength > 0 {
		resp.Body.Close()
		return resp.ContentLength, nil
	}
	if resp != nil {
		resp.Body.Close()
	}
	// Fall back to a one-byte range and its Content-Range total.
	req, err = http.NewRequest(http.MethodGet, url, nil)
	if err != nil {
		return 0, err
	}
	req.Header.Set("Range", "bytes=0-0")
	resp, err = client.Do(req)
	if err != nil {
		return 0, err
	}
	defer resp.Body.Close()
	io.Copy(io.Discard, resp.Body)
	cr := resp.Header.Get("Content-Range")
	if i := strings.LastIndex(cr, "/"); i >= 0 {
		if n, err := strconv.ParseInt(cr[i+1:], 10, 64); err == nil && n > 0 {
			return n, nil
		}
	}
	if resp.ContentLength > 0 {
		return resp.ContentLength, nil
	}
	return 0, fmt.Errorf("cannot determine IPSW size from %s (status %s)", url, resp.Status)
}

func (r *rangeIPSW) fetchedBytes() int64 { return r.fetched.Load() }

// block returns the rangeBlockSize block starting at blockStart (the last may be short).
func (r *rangeIPSW) block(blockStart int64) ([]byte, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if b, ok := r.blocks[blockStart]; ok {
		return b, nil
	}
	end := min(blockStart+rangeBlockSize, r.size) - 1
	var data []byte
	var lastErr error
	for attempt := 0; attempt < 3; attempt++ {
		if attempt > 0 {
			time.Sleep(time.Duration(attempt) * time.Second)
		}
		req, err := http.NewRequest(http.MethodGet, r.url, nil)
		if err != nil {
			return nil, err
		}
		req.Header.Set("Range", fmt.Sprintf("bytes=%d-%d", blockStart, end))
		resp, err := r.client.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		body, err := io.ReadAll(resp.Body)
		resp.Body.Close()
		if err != nil {
			lastErr = err
			continue
		}
		if resp.StatusCode != http.StatusPartialContent && resp.StatusCode != http.StatusOK {
			lastErr = fmt.Errorf("range %d-%d: %s", blockStart, end, resp.Status)
			continue
		}
		data = body
		lastErr = nil
		break
	}
	if lastErr != nil {
		return nil, lastErr
	}
	if int64(len(data)) != end-blockStart+1 {
		return nil, fmt.Errorf("range %d-%d: got %d bytes", blockStart, end, len(data))
	}
	r.fetched.Add(int64(len(data)))
	if len(r.blocks) >= 16 {
		for k := range r.blocks {
			delete(r.blocks, k)
			break
		}
	}
	r.blocks[blockStart] = data
	return data, nil
}

func (r *rangeIPSW) ReadAt(p []byte, off int64) (int, error) {
	if off < 0 {
		return 0, fmt.Errorf("negative offset %d", off)
	}
	if off >= r.size {
		return 0, io.EOF
	}
	read := 0
	for read < len(p) && off+int64(read) < r.size {
		blockStart := (off + int64(read)) / rangeBlockSize * rangeBlockSize
		b, err := r.block(blockStart)
		if err != nil {
			return read, err
		}
		n := copy(p[read:], b[off+int64(read)-blockStart:])
		read += n
	}
	if read < len(p) {
		return read, io.EOF
	}
	return read, nil
}

var _ io.ReaderAt = (*rangeIPSW)(nil)
