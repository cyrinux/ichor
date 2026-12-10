package ichorgo

import (
	"errors"
	"sync"
	"time"
)

// ttlCache keeps each answer worth keeping for ttl, per key, and fetches a key once at a
// time: a screen asking about many pods of one namespace starts one batch of reviews, the
// other callers wait for its answer.
type ttlCache[V any] struct {
	mu       sync.Mutex
	ttl      time.Duration
	now      func() time.Time
	keep     func(V) bool // nil keeps every answer
	entries  map[string]ttlEntry[V]
	inflight map[string]*ttlCall[V]
}

type ttlEntry[V any] struct {
	value V
	at    time.Time
}

// ttlCall is one fetch in flight; done is closed once value and err are set.
type ttlCall[V any] struct {
	done  chan struct{}
	value V
	err   error
}

// errFetchAborted is what the callers waiting on a fetch get when it panicked.
var errFetchAborted = errors.New("the read stopped before it answered")

// accessCache keeps each complete can-I answer for ttl: a review that could not be asked may
// answer next time.
type accessCache = ttlCache[kubeActionAccess]

var actionAccess = newAccessCache(accessCacheTTL)

func newAccessCache(ttl time.Duration) *accessCache {
	return newTTLCache(ttl, func(a kubeActionAccess) bool { return !a.hasUnknown() })
}

func newTTLCache[V any](ttl time.Duration, keep func(V) bool) *ttlCache[V] {
	return &ttlCache[V]{ttl: ttl, now: time.Now, keep: keep, entries: map[string]ttlEntry[V]{}, inflight: map[string]*ttlCall[V]{}}
}

// clear drops every answer: the actions to check changed (a user plugin turned on or off).
func (c *ttlCache[V]) clear() {
	c.mu.Lock()
	defer c.mu.Unlock()

	clear(c.entries)
}

// get is key's answer: a fresh one kept, the one a fetch in flight brings, or fetch's.
func (c *ttlCache[V]) get(key string, fetch func() (V, error)) (V, error) {
	c.mu.Lock()

	if e, ok := c.entries[key]; ok && c.now().Sub(e.at) < c.ttl {
		c.mu.Unlock()

		return e.value, nil
	}

	if call, ok := c.inflight[key]; ok {
		c.mu.Unlock()
		<-call.done

		return call.value, call.err
	}

	call := &ttlCall[V]{done: make(chan struct{}), err: errFetchAborted}
	c.inflight[key] = call
	c.mu.Unlock()

	defer c.finish(key, call)

	call.value, call.err = fetch()
	if call.err != nil {
		var zero V

		return zero, call.err
	}

	return call.value, nil
}

// finish keeps call's answer when it is worth it and wakes the callers waiting on it.
func (c *ttlCache[V]) finish(key string, call *ttlCall[V]) {
	c.mu.Lock()
	defer close(call.done)
	defer c.mu.Unlock()

	delete(c.inflight, key)

	if call.err != nil {
		var zero V
		call.value = zero

		return
	}

	if c.keep != nil && !c.keep(call.value) {
		return
	}

	for k, e := range c.entries {
		if c.now().Sub(e.at) >= c.ttl {
			delete(c.entries, k)
		}
	}

	c.entries[key] = ttlEntry[V]{call.value, c.now()}
}
