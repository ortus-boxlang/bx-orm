/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm.hibernate.id;

import static com.google.common.truth.Truth.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The {@code generator="uuid7"} value itself: RFC 9562 version 7 layout, text format and ordering.
 */
public class UuidV7GeneratorTest {

	private static final Pattern CANONICAL = Pattern.compile( "^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$" );

	@DisplayName( "It makes a 36-character lowercase version 7, RFC 9562 variant UUID" )
	@Test
	public void testFormatVersionAndVariant() {
		String	id		= UuidV7Generator.next();
		UUID	uuid	= UUID.fromString( id );

		assertThat( id ).hasLength( 36 );
		assertThat( id ).matches( CANONICAL );
		assertThat( uuid.version() ).isEqualTo( 7 );
		assertThat( uuid.variant() ).isEqualTo( 2 );
		assertThat( new UuidV7Generator().getGeneratedType() ).isEqualTo( String.class );
		assertThat( new UuidV7Generator().generate( null, null ) ).isInstanceOf( String.class );
	}

	@DisplayName( "It stores the current Unix time in milliseconds in the first 48 bits" )
	@Test
	public void testTimestamp() {
		long	before	= System.currentTimeMillis();
		UUID	uuid	= UuidV7Generator.nextUUID();
		long	after	= System.currentTimeMillis();

		// The time field can run at most a little ahead of the clock when a millisecond's sequence is used up.
		assertThat( UuidV7Generator.timestampOf( uuid ) ).isAtLeast( before );
		assertThat( UuidV7Generator.timestampOf( uuid ) ).isAtMost( after + 1000 );
	}

	@DisplayName( "Ids made in a tight loop are unique and increase, as text and as UUIDs" )
	@Test
	public void testOrderingInTightLoop() {
		List<String> ids = new ArrayList<>();
		for ( int i = 0; i < 10_000; i++ ) {
			ids.add( UuidV7Generator.next() );
		}

		List<String> sorted = new ArrayList<>( ids );
		Collections.sort( sorted );
		assertThat( ids ).isEqualTo( sorted );
		assertThat( new HashSet<>( ids ) ).hasSize( ids.size() );
		for ( int i = 1; i < ids.size(); i++ ) {
			assertThat( UUID.fromString( ids.get( i ) ).compareTo( UUID.fromString( ids.get( i - 1 ) ) ) ).isGreaterThan( 0 );
		}
	}

	@DisplayName( "Ids made from several threads at once are all unique" )
	@Test
	public void testUniqueAcrossThreads() throws InterruptedException {
		ConcurrentLinkedQueue<String>	ids		= new ConcurrentLinkedQueue<>();
		List<Thread>					threads	= new ArrayList<>();
		for ( int t = 0; t < 8; t++ ) {
			threads.add( Thread.ofPlatform().start( () -> {
				for ( int i = 0; i < 5_000; i++ ) {
					ids.add( UuidV7Generator.next() );
				}
			} ) );
		}
		for ( Thread thread : threads ) {
			thread.join();
		}
		Set<String> unique = new HashSet<>( ids );
		assertThat( unique ).hasSize( 40_000 );
	}

	@DisplayName( "The layout puts the time, version, sequence, variant and random bits where RFC 9562 says" )
	@Test
	public void testBuildLayout() {
		UUID uuid = UuidV7Generator.build( 0x0123456789ABL, 0xABC, -1L );
		assertThat( uuid.toString() ).isEqualTo( "01234567-89ab-7abc-bfff-ffffffffffff" );
		assertThat( UuidV7Generator.timestampOf( uuid ) ).isEqualTo( 0x0123456789ABL );

		UUID zero = UuidV7Generator.build( 0L, 0, 0L );
		assertThat( zero.toString() ).isEqualTo( "00000000-0000-7000-8000-000000000000" );
	}
}
