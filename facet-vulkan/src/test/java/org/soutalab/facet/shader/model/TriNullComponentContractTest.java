package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TriNullComponentContractTest {

	@Test
	void nullComponentRendersInsteadOfThrowing() {
		// equals is null-tolerant, so a Tri with a null component is a
		// legal value; printing it (logging, assertion messages) must
		// not throw where equals and hashCode accept it.
		assertEquals("First: null Second: b Third: c",
				new Tri<String, String, String>(null, "b", "c").toString());
		assertEquals("First: a Second: null Third: c",
				new Tri<String, String, String>("a", null, "c").toString());
		assertEquals("First: a Second: b Third: null",
				new Tri<String, String, String>("a", "b", null).toString());
		assertEquals("First: null Second: null Third: null",
				new Tri<String, String, String>(null, null, null).toString());
		// The null-carrying values equals/hashCode already accepted.
		assertEquals(new Tri<String, String, String>(null, "b", null),
				new Tri<String, String, String>(null, "b", null));
		assertEquals(new Tri<String, String, String>(null, "b", null).hashCode(),
				new Tri<String, String, String>(null, "b", null).hashCode());
	}

	@Test
	void nonNullRenderingIsUnchanged() {
		assertEquals("First: colortex7 Second: 2 Third: true",
				new Tri<>("colortex7", 2, true).toString());
	}
}
