package api

import (
	"net/http"

	"perch/backend/internal/identify"
)

func (d Deps) identify(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Barcode string
		Blocks  []identify.Block
	}
	if readJSON(w, r, &in) {
		writeJSON(w, http.StatusOK, d.Identify.Identify(r.Context(), in.Barcode, in.Blocks))
	}
}
