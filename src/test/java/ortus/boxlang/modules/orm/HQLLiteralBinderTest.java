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
package ortus.boxlang.modules.orm;

import static com.google.common.truth.Truth.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName( "HQLLiteralBinder rewrites compared integer literals" )
public class HQLLiteralBinderTest {

	@Test
	@DisplayName( "replaces literals on either side of =, <> and !=" )
	public void testOperators() {
		HQLLiteralBinder.Rewrite rewrite = HQLLiteralBinder.rewrite( "from P p where p.a = 1 and p.b <> 0 and p.c != 7 and 5 = p.d" );
		assertThat( rewrite.hql() ).isEqualTo( "from P p where p.a = ?1 and p.b <> ?2 and p.c != ?3 and ?4 = p.d" );
		assertThat( rewrite.values() ).isEqualTo( List.of( 1, 0, 7, 5 ) );
		assertThat( rewrite.firstIndex() ).isEqualTo( 1 );
	}

	@Test
	@DisplayName( "numbers after the query's own parameters" )
	public void testAfterParameters() {
		HQLLiteralBinder.Rewrite rewrite = HQLLiteralBinder.rewrite( "from P p where p.t = ?1 and p.a=1 and p.u in (?2, ?3)" );
		assertThat( rewrite.hql() ).isEqualTo( "from P p where p.t = ?1 and p.a=?4 and p.u in (?2, ?3)" );
		assertThat( rewrite.firstIndex() ).isEqualTo( 4 );
	}

	@Test
	@DisplayName( "leaves strings, decimals, arithmetic, literal pairs and other operators alone" )
	public void testUntouched() {
		assertThat( HQLLiteralBinder.rewrite( "from P p where p.t = 'a = 1' and p.x = 1.5 and p.y = 1 + 2 and 1 = 1 and p.z >= 1 and p.w <= 2 and p.v = -1" ) )
		    .isNull();
		assertThat( HQLLiteralBinder.rewrite( "from P p where p.t = 'it''s = 1' and p.a = 1" ).hql() )
		    .isEqualTo( "from P p where p.t = 'it''s = 1' and p.a = ?1" );
	}

	@Test
	@DisplayName( "uses a Long for values beyond an int" )
	public void testLong() {
		assertThat( HQLLiteralBinder.rewrite( "from P p where p.a = 3000000000" ).values() ).isEqualTo( List.of( 3000000000L ) );
	}

	@Test
	@DisplayName( "recognizes Hibernate's comparison error with an integer" )
	public void testMismatch() {
		String message = "Cannot compare left expression of type 'java.lang.Boolean' with right expression of type 'java.lang.Integer'";
		assertThat( HQLLiteralBinder.isLiteralMismatch( new IllegalArgumentException( "wrapped", new IllegalStateException( message ) ) ) ).isTrue();
		assertThat( HQLLiteralBinder.isLiteralMismatch( new IllegalStateException(
		    "Cannot compare left expression of type 'java.lang.Long' with right expression of type 'java.lang.String'" ) ) ).isTrue();
		assertThat( HQLLiteralBinder.isLiteralMismatch( new IllegalStateException(
		    "Cannot compare left expression of type 'Blog' with right expression of type 'java.lang.String'" ) ) ).isFalse();
		assertThat( HQLLiteralBinder.isLiteralMismatch( new RuntimeException( ( String ) null ) ) ).isFalse();
	}
}
